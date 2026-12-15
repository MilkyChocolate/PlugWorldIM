"""Actual isolated Caddy HTTPS acceptance; never run against an existing deployment."""
from concurrent.futures import ThreadPoolExecutor
import hashlib
import http.client
import importlib.util
import json
import secrets
import sys
import time
import unittest
import uuid
from websockets.sync.client import connect
from contract_support import ROOT, document, validate_response

spec = importlib.util.spec_from_file_location('deployment_fixture', ROOT / 'tests/deploy/test_deploy_integration.py')
deployment = importlib.util.module_from_spec(spec)
spec.loader.exec_module(deployment)


def uid():
    return str(uuid.uuid4())


class HttpIntegration(deployment.DeploymentIntegration):
    # Reuse the production image build, random port, isolated credentials/CA and owned cleanup.
    # The runner below explicitly selects this class's own tests, not the inherited deployment suite.
    @classmethod
    def setUpClass(cls):
        super().setUpClass()
        cls.docs = {name: document(name) for name in ('auth', 'friends', 'groups', 'sync')}
        cls.accounts = {}
        prefix = 'http' + secrets.token_hex(7)
        password = secrets.token_urlsafe(30)
        for label in ('alice', 'bob', 'carol'):
            user = cls.request('POST', '/v1/auth/register', {
                'username': prefix + label, 'password': password, 'displayName': label}, expected=201)['user']
            identity = cls.request('POST', '/v1/auth/login', {
                'username': prefix + label, 'password': password, **cls.client})
            cls.accounts[label] = {'id': str(uuid.UUID(user['userId'])), 'token': identity['tokens']['accessToken']}

    @classmethod
    def raw(cls, method, path, body=None, token=None):
        connection = http.client.HTTPSConnection('localhost', cls.port, context=cls.context, timeout=40)
        headers = {'Content-Type': 'application/json'}
        if token:
            headers['Authorization'] = 'Bearer ' + token
        try:
            connection.request(method, path, json.dumps(body) if isinstance(body, dict) else body, headers)
            response = connection.getresponse()
            return response.status, dict((k.lower(), v) for k, v in response.getheaders()), response.read()
        finally:
            connection.close()

    def api(self, name, template, method, path, expected, body=None, actor='alice', token=None):
        credential = self.accounts[actor]['token'] if token is None and actor else token
        status, headers, raw = self.raw(method, path, body, credential)
        self.assertEqual(expected, status, '%s %s' % (method, path.split('?')[0]))
        self.assertEqual('no-store', headers.get('cache-control'))
        if status == 204:
            self.assertEqual(b'', raw)
            validate_response(self.docs[name], template, method, status, None)
            return None
        self.assertTrue(headers.get('content-type', '').startswith('application/json'))
        result = json.loads(raw)
        validate_response(self.docs[name], template, method, status, result)
        return result

    @classmethod
    def events(cls, conversation):
        conversation = str(uuid.UUID(conversation))
        return int(cls.sql("SELECT count(*) FROM user_sync_events WHERE payload->>'subjectId'='%s';" % conversation).stdout.strip())

    def page(self, actor='alice', suffix='', expected=200):
        request = uid()
        result = self.api('groups', '/v1/conversations', 'GET',
                          '/v1/conversations?requestId=' + request + suffix, expected, actor=actor)
        self.assertEqual(request, result['requestId'])
        return result

    def test_http_01_local_swagger_and_contract_routes(self):
        for name in ('auth', 'friends', 'groups', 'sync'):
            status, headers, raw = self.raw('GET', '/openapi/' + name + '.openapi.json')
            self.assertEqual(200, status)
            self.assertEqual(self.docs[name], json.loads(raw))
            self.assertEqual('no-store', headers.get('cache-control'))
        for path in ('/docs/', '/docs/app.js', '/docs/site.css', '/docs/vendor/swagger-ui-bundle.js',
                     '/docs/vendor/swagger-ui.css', '/docs/vendor/LICENSE', '/docs/vendor/NOTICE',
                     '/docs/vendor/swagger-ui-bundle.js.LICENSE.txt'):
            status, headers, raw = self.raw('GET', path)
            self.assertEqual(200, status, path)
            self.assertTrue(raw)
            self.assertEqual('nosniff', headers.get('x-content-type-options'))
        lock = json.loads((ROOT / 'docs/swagger/vendor-lock.json').read_text())
        for name, digest in lock['sha256_lf'].items():
            _, _, raw = self.raw('GET', '/docs/vendor/' + name)
            self.assertEqual(digest, hashlib.sha256(raw.replace(b'\r\n', b'\n')).hexdigest())
        status, headers, _ = self.raw('GET', '/docs')
        self.assertEqual(308, status)
        self.assertEqual('/docs/', headers.get('location'))
        for path in ('/AGENTS.md', '/docs/../../AGENTS.md', '/docs/%2e%2e/%2e%2e/AGENTS.md',
                     '/openapi/unknown.json', '/openapi/../AGENTS.md', '/docs/vendor-lock.json',
                     '/docs/prepare.py', '/__infra/health'):
            self.assertEqual(404, self.raw('GET', path)[0], path)

    def test_http_02_friends_concurrent_unique_direct_and_errors(self):
        a, b, c = (self.accounts[label] for label in ('alice', 'bob', 'carol'))
        def add(pair):
            actor, target = pair
            status, headers, raw = self.raw('PUT', '/v1/friends/' + target['id'], token=actor['token'])
            self.assertIn(status, (200, 201))
            self.assertEqual('no-store', headers.get('cache-control'))
            data = json.loads(raw)
            validate_response(self.docs['friends'], '/v1/friends/{friendUserId}', 'PUT', status, data)
            return status, data
        with ThreadPoolExecutor(max_workers=2) as pool:
            results = list(pool.map(add, ((a, b), (b, a))))
        self.assertEqual([200, 201], sorted(status for status, _ in results))
        direct = results[0][1]['directConversationId']
        self.assertEqual(direct, results[1][1]['directConversationId'])
        for _, result in results:
            self.assertEqual(direct, result['friendshipId'])
            self.assertEqual(sorted([a['id'], b['id']]), result['memberUserIds'])
        self.assertEqual(4, self.events(direct))
        replay = self.api('friends', '/v1/friends/{friendUserId}', 'PUT', '/v1/friends/' + b['id'], 200)
        self.assertEqual(direct, replay['directConversationId'])
        self.assertEqual(4, self.events(direct))
        self.api('friends', '/v1/friends/{friendUserId}', 'PUT', '/v1/friends/' + c['id'], 201)
        friends = self.api('friends', '/v1/friends', 'GET', '/v1/friends', 200)['friends']
        self.assertEqual([b['id'], c['id']], [entry['user']['userId'] for entry in friends])
        for path, code in (('/v1/friends?unknown=1', 400), ('/v1/friends', 401)):
            result = self.api('friends', '/v1/friends', 'GET', path, code, actor=None if code == 401 else 'alice')
            uuid.UUID(result['requestId'])
        self.api('friends', '/v1/friends/{friendUserId}', 'PUT', '/v1/friends/' + a['id'], 422)
        self.api('friends', '/v1/friends/{friendUserId}', 'PUT', '/v1/friends/' + uid(), 404)

    def test_http_03_group_receipts_authorization_and_atomic_events(self):
        a, b, c = (self.accounts[label] for label in ('alice', 'bob', 'carol'))
        request = {'requestId': uid(), 'memberUserIds': [b['id'].upper(), b['id']]}
        created = self.api('groups', '/v1/groups', 'POST', '/v1/groups', 201, request)
        type(self).group = str(uuid.UUID(created['conversationId']))
        self.assertEqual(request['requestId'], created['requestId'])
        self.assertEqual(sorted([a['id'], b['id']]), created['addedMemberUserIds'])
        self.assertEqual(6, self.events(self.group))
        self.assertEqual(created, self.api('groups', '/v1/groups', 'POST', '/v1/groups', 201,
                                         {**request, 'memberUserIds': [b['id']]}))
        self.assertEqual(6, self.events(self.group))
        conflict = self.api('groups', '/v1/groups', 'POST', '/v1/groups', 409,
                            {**request, 'memberUserIds': [c['id']]})
        self.assertEqual(request['requestId'], conflict['requestId'])
        path = '/v1/groups/' + self.group + '/members'
        denied_request = {'requestId': uid(), 'memberUserIds': [a['id']]}
        denied = self.api('groups', '/v1/groups/{conversationId}/members', 'POST', path, 403, denied_request, actor='carol')
        self.assertEqual(denied_request['requestId'], denied['requestId'])
        before_invitation = self.page(actor='carol')['items']
        self.assertNotIn(self.group, {row['conversationId'] for row in before_invitation})
        self.assertEqual('0', self.sql("SELECT count(*) FROM group_operation_receipts WHERE actor_id='%s';" % c['id']).stdout.strip())
        self.assertEqual(6, self.events(self.group))
        invitation = {'requestId': uid(), 'memberUserIds': [c['id']]}
        added = self.api('groups', '/v1/groups/{conversationId}/members', 'POST', path, 200, invitation)
        self.assertEqual([c['id']], added['addedMemberUserIds'])
        self.assertEqual(12, self.events(self.group))
        self.assertEqual(added, self.api('groups', '/v1/groups/{conversationId}/members', 'POST', path, 200, invitation))
        self.assertEqual(created, self.api('groups', '/v1/groups', 'POST', '/v1/groups', 201, request))
        self.assertEqual(12, self.events(self.group))
        unchanged = self.api('groups', '/v1/groups/{conversationId}/members', 'POST', path, 200,
                             {'requestId': uid(), 'memberUserIds': [b['id']]})
        self.assertEqual([], unchanged['addedMemberUserIds'])
        self.assertEqual(12, self.events(self.group))
        unknown = {'requestId': uid(), 'memberUserIds': [uid()]}
        self.api('groups', '/v1/groups/{conversationId}/members', 'POST', path, 403, unknown)
        self.assertEqual(12, self.events(self.group))

    def test_http_07_auth_lifecycle_and_exact_user_search(self):
        username = 'auth' + secrets.token_hex(9)
        password = secrets.token_urlsafe(30)
        registration = {'username': username.upper(), 'password': password, 'displayName': 'Auth test'}
        user = self.api('auth', '/v1/auth/register', 'POST', '/v1/auth/register', 201,
                        registration, actor=None)['user']
        self.assertEqual(username, user['username'])
        duplicate = self.api('auth', '/v1/auth/register', 'POST', '/v1/auth/register', 409,
                             {**registration, 'username': username}, actor=None)
        self.assertEqual('USERNAME_ALREADY_EXISTS', duplicate['error']['code'])
        login = {'username': username, 'password': password, **self.client}
        first = self.api('auth', '/v1/auth/login', 'POST', '/v1/auth/login', 200, login, actor=None)
        self.assertFalse(first['replacedExistingSession'])
        self.assertEqual(user['userId'], first['session']['userId'])
        old_access = first['tokens']['accessToken']
        def me(token, status=200):
            return self.api('auth', '/v1/users/me', 'GET', '/v1/users/me', status, actor=None, token=token)
        self.assertEqual(user, me(old_access)['user'])
        found = self.api('auth', '/v1/users/search', 'GET', '/v1/users/search?username=' + username.upper(),
                         200, actor=None, token=old_access)
        self.assertEqual([user], found['users'])
        missing = self.api('auth', '/v1/users/search', 'GET', '/v1/users/search?username=missing' + secrets.token_hex(8),
                           200, actor=None, token=old_access)
        self.assertEqual([], missing['users'])
        refresh = {'refreshToken': first['tokens']['refreshToken'], **self.client}
        mismatch = self.api('auth', '/v1/auth/refresh/native', 'POST', '/v1/auth/refresh/native', 401,
                            {**refresh, 'deviceId': 'different-device'}, actor=None)
        self.assertEqual('AUTH_CLIENT_TYPE_MISMATCH', mismatch['error']['code'])
        renewed = self.api('auth', '/v1/auth/refresh/native', 'POST', '/v1/auth/refresh/native', 200,
                           refresh, actor=None)
        self.assertEqual(first['session'], renewed['session'])
        self.assertFalse(renewed['replacedExistingSession'])
        self.assertNotEqual(first['tokens']['refreshToken'], renewed['tokens']['refreshToken'])
        self.assertEqual(user, me(old_access)['user'])
        replay = self.api('auth', '/v1/auth/refresh/native', 'POST', '/v1/auth/refresh/native', 401,
                          refresh, actor=None)
        self.assertEqual('AUTH_REFRESH_REVOKED', replay['error']['code'])
        second = self.api('auth', '/v1/auth/login', 'POST', '/v1/auth/login', 200, login, actor=None)
        self.assertTrue(second['replacedExistingSession'])
        self.assertEqual(first['session']['sessionEpoch'] + 1, second['session']['sessionEpoch'])
        self.assertNotEqual(first['session']['sessionId'], second['session']['sessionId'])
        self.assertEqual('AUTH_SESSION_EPOCH_STALE', me(old_access, 401)['error']['code'])
        revoked_refresh = self.api('auth', '/v1/auth/refresh/native', 'POST', '/v1/auth/refresh/native', 401,
                                   {**refresh, 'refreshToken': renewed['tokens']['refreshToken']}, actor=None)
        self.assertEqual('AUTH_REFRESH_REVOKED', revoked_refresh['error']['code'])
        current = second['tokens']['accessToken']
        self.api('auth', '/v1/auth/logout', 'POST', '/v1/auth/logout', 204, actor=None, token=current)
        self.assertEqual('AUTH_SESSION_REVOKED', me(current, 401)['error']['code'])
        logout_again = self.api('auth', '/v1/auth/logout', 'POST', '/v1/auth/logout', 401,
                                actor=None, token=current)
        self.assertEqual('AUTH_SESSION_REVOKED', logout_again['error']['code'])
        after_logout = self.api('auth', '/v1/auth/refresh/native', 'POST', '/v1/auth/refresh/native', 401,
                                {**refresh, 'refreshToken': second['tokens']['refreshToken']}, actor=None)
        self.assertEqual('AUTH_REFRESH_REVOKED', after_logout['error']['code'])

    def test_http_08_auth_rejections_and_tracking_ids(self):
        login = {'username': 'unknown' + secrets.token_hex(8), 'password': secrets.token_urlsafe(30), **self.client}
        for body, expected, code in (
                (login, 401, 'AUTH_INVALID_CREDENTIALS'),
                ({**login, 'protocolVersion': '2'}, 426, 'PROTOCOL_VERSION_UNSUPPORTED'),
                ({**login, 'protocolVersion': 1}, 400, 'VALIDATION_FAILED'),
                ({**login, 'clientType': 'WEB'}, 400, 'VALIDATION_FAILED'),
                ({**login, 'requestId': uid()}, 400, 'VALIDATION_FAILED'),
                ({**login, 'username': 'validname\n'}, 400, 'VALIDATION_FAILED'),
                ('{"username":"first","username":"second"}', 400, 'VALIDATION_FAILED'),
                ('{} {}', 400, 'VALIDATION_FAILED')):
            result = self.api('auth', '/v1/auth/login', 'POST', '/v1/auth/login', expected, body, actor=None)
            self.assertEqual(code, result['error']['code'])
            uuid.UUID(result['requestId'])
            if isinstance(body, dict) and 'requestId' in body:
                self.assertNotEqual(body['requestId'], result['requestId'])
        for suffix in ('', '?username=abc&username=def', '?username=abc&unknown=1', '?username=bad%20name'):
            result = self.api('auth', '/v1/users/search', 'GET', '/v1/users/search' + suffix, 400)
            self.assertEqual('VALIDATION_FAILED', result['error']['code'])
        for token, code in ((None, 'AUTH_REQUIRED'), ('invalid-test-token', 'AUTH_TOKEN_INVALID')):
            result = self.api('auth', '/v1/users/me', 'GET', '/v1/users/me', 401, actor=None, token=token)
            self.assertEqual(code, result['error']['code'])
        status, _, raw = self.raw('POST', '/v1/auth/login', 'x' * 65537)
        self.assertEqual(413, status)
        self.assertEqual(b'', raw)  # Gateway rejects before CoreAuth's canonical handler.

    def test_http_04_request_id_binding_boundaries(self):
        b = self.accounts['bob']
        for body, actor, token, status, echoed in (
                ({'requestId': uid(), 'memberUserIds': []}, 'alice', None, 400, True),
                ({'requestId': uid(), 'memberUserIds': [b['id']], 'unknown': True}, 'alice', None, 400, False),
                ({'requestId': uid(), 'memberUserIds': [b['id']]}, None, None, 401, False),
                ({'requestId': uid(), 'memberUserIds': [b['id']]}, None, 'invalid-test-token', 401, True)):
            result = self.api('groups', '/v1/groups', 'POST', '/v1/groups', status, body, actor=actor, token=token)
            uuid.UUID(result['requestId'])
            self.assertEqual(echoed, result['requestId'] == body['requestId'])
        request = uid()
        bad = self.api('groups', '/v1/conversations', 'GET',
                       '/v1/conversations?requestId=' + request + '&unknown=1', 400)
        self.assertNotEqual(request, bad['requestId'])
        for suffix in ('&limit=0', '&afterConversationId=' + uid()):
            self.page(suffix=suffix, expected=400)

    def test_http_05_full_member_pages_and_nonfriend_visibility(self):
        rows, cursors = [], set()
        suffix = '&limit=2'
        while True:
            page = self.page(suffix=suffix)
            keys = [(row['conversationId'], row['member']['user']['userId']) for row in page['items']]
            self.assertEqual(sorted(keys), keys)
            self.assertTrue(set(keys).isdisjoint(rows))
            if rows and keys:
                self.assertLess(rows[-1], keys[0])
            rows.extend(keys)
            if not page['hasMore']:
                self.assertEqual({'afterConversationId': '', 'afterMemberUserId': ''}, page['next'])
                break
            self.assertTrue(keys)
            next_key = (page['next']['afterConversationId'], page['next']['afterMemberUserId'])
            self.assertEqual(keys[-1], next_key)
            self.assertNotIn(next_key, cursors)
            cursors.add(next_key)
            suffix = '&limit=2&afterConversationId=' + next_key[0] + '&afterMemberUserId=' + next_key[1]
        self.assertEqual(7, len(rows))
        self.assertEqual(set(a['id'] for a in self.accounts.values()), {u for g, u in rows if g == self.group})
        carol = self.page(actor='carol')
        self.assertEqual(3, len([row for row in carol['items'] if row['conversationId'] == self.group]))
        self.assertEqual(400, self.raw('GET', '/v1/conversations?requestId=' + uid()
                         + '&afterConversationId=' + uid() + '&afterMemberUserId=' + uid(),
                         token=self.accounts['alice']['token'])[0])

    def test_http_06_database_failure_is_not_success_and_recovers(self):
        body = {'requestId': uid(), 'memberUserIds': [self.accounts['bob']['id']]}
        try:
            self.compose(['stop', 'postgres'])
            # Gateway's 10s upstream timeout can precede Core's DB failure response.
            # Infrastructure failures are not guaranteed to use the GroupsHttp envelope.
            status, _, raw = self.raw('POST', '/v1/groups', body, self.accounts['alice']['token'])
            self.assertTrue(500 <= status <= 599, 'DB outage must fail explicitly, never succeed')
            text = raw.decode('utf-8', errors='replace')
            credentials = [account['token'] for account in self.accounts.values()]
            credentials.extend(path.read_text().strip() for path in (self.local / 'secrets').iterdir() if path.is_file())
            def secret_values(value):
                if isinstance(value, dict):
                    for key, child in value.items():
                        if any(word in key.lower() for word in ('password', 'secret', 'key', 'token')) and isinstance(child, str):
                            yield child
                        else:
                            yield from secret_values(child)
                elif isinstance(value, list):
                    for child in value:
                        yield from secret_values(child)
            for role in ('core', 'gateway'):
                credentials.extend(secret_values(json.loads((self.local / role / 'config.json').read_text())))
            self.assertFalse(any(secret and secret in text for secret in credentials),
                             'Infrastructure response disclosed a credential')
            for marker in ('jdbc:', 'org.postgresql', 'org.springframework', 'java.net.',
                           'java.lang.', 'HikariPool', 'Exception', '"trace"',
                           '"conversationId"', '"addedMemberUserIds"'):
                self.assertNotIn(marker, text, 'Infrastructure response disclosed internals or a successful result')
        finally:
            self.compose(['start', 'postgres'])
            self.wait(lambda: self.role_health('core') == 'healthy' and self.role_health('gateway') == 'healthy',
                      'both roles recover after isolated DB fault', seconds=150)
        self.api('friends', '/v1/friends', 'GET', '/v1/friends', 200)
        # A transport 5xx does not establish rollback: retain the original identity.
        confirmed = self.api('groups', '/v1/groups', 'POST', '/v1/groups', 201, body)
        self.assertEqual(body['requestId'], confirmed['requestId'])
        self.assertEqual(confirmed, self.api('groups', '/v1/groups', 'POST', '/v1/groups', 201, body))
        self.assertEqual(6, self.events(confirmed['conversationId']))
        self.assertEqual('1', self.sql("SELECT count(*) FROM group_operation_receipts WHERE actor_id='%s' AND request_id='%s';"
                                     % (self.accounts['alice']['id'], body['requestId'])).stdout.strip())
        self.assertEqual(12, self.events(self.group))


    def test_http_09_sync_history_pagination_and_rejections(self):
        a, b, c = (self.accounts[label] for label in ('alice', 'bob', 'carol'))
        for target in (b, c):
            status, _, _ = self.raw('PUT', '/v1/friends/' + target['id'], token=a['token'])
            self.assertIn(status, (200, 201))
        created = self.api('groups', '/v1/groups', 'POST', '/v1/groups', 201,
                           {'requestId': uid(), 'memberUserIds': [b['id']]})
        group = created['conversationId']
        user_path = '/v1/sync/user'
        history_path = '/v1/sync/conversation'

        def sync_user(cursor='0', actor='carol', expected=200, **changes):
            body = {'syncVersion': '1.0', 'type': 'sync.user.request',
                    'requestId': uid(), 'cursor': cursor, 'limit': 1, **changes}
            result = self.api('sync', user_path, 'POST', user_path, expected, body, actor=actor)
            self.assertEqual(body['requestId'], result['requestId'])
            return result

        def history(after=0, actor='carol', expected=200):
            body = {'syncVersion': '1.0', 'type': 'sync.conversation.request',
                    'requestId': uid(), 'conversationId': group, 'afterSeq': after, 'limit': 1}
            result = self.api('sync', history_path, 'POST', history_path, expected, body, actor=actor)
            self.assertEqual(body['requestId'], result['requestId'])
            return result

        # Use the same trusted WSS transport as deployment acceptance to produce real history.
        sent = []
        with connect(f'wss://localhost:{self.port}/v1/ws', ssl=self.context,
                     origin='http://tauri.localhost', proxy=None, open_timeout=10, close_timeout=4) as ws:
            def frame(kind, payload, expected_type):
                rid = uid()
                ws.send(json.dumps({'protocolVersion': '1.0', 'type': kind,
                                    'requestId': rid, 'payload': payload}))
                deadline = time.monotonic() + 15
                while True:
                    remaining = deadline - time.monotonic()
                    self.assertGreater(remaining, 0, 'Timed out waiting for WSS acknowledgement')
                    reply = json.loads(ws.recv(remaining))
                    if reply.get('type') == 'message.created':
                        continue
                    self.assertEqual(expected_type, reply['type'])
                    self.assertEqual(rid, reply['requestId'])
                    return rid, reply['payload']

            _, binding = frame('auth.bind', {'accessToken': a['token']}, 'auth.ack')
            self.assertEqual('bound', binding['status'])
            for sequence in (1, 2):
                content = {'kind': 'TEXT', 'text': 'sync history test ' + str(sequence)}
                rid, ack = frame('message.send', {'conversationId': group, 'content': content},
                                 'message.ack')
                self.assertEqual('committed', ack['status'])
                self.assertEqual(group, ack['conversationId'])
                self.assertEqual(sequence, ack['seq'])
                sent.append((rid, ack['messageId'], content))

        self.assertEqual('AUTHORIZATION_DENIED', history(expected=403)['error']['code'])
        self.api('groups', '/v1/groups/{conversationId}/members', 'POST',
                 '/v1/groups/' + group + '/members', 200,
                 {'requestId': uid(), 'memberUserIds': [c['id']]})

        first = history()
        second = history(after=first['messages'][0]['seq'])
        self.assertTrue(first['hasMore'])
        self.assertFalse(second['hasMore'])
        self.assertEqual([1, 2], [row['seq'] for row in first['messages'] + second['messages']])
        for page, (rid, mid, content) in zip((first, second), sent):
            self.assertEqual(1, len(page['messages']))
            message = page['messages'][0]
            self.assertEqual(group, message['conversationId'])
            self.assertEqual(a['id'], message['senderId'])
            self.assertEqual((rid, mid, content),
                             (message['requestId'], message['messageId'], message['content']))
        self.assertEqual(first['messages'], history()['messages'])
        empty = history(after=2)
        self.assertEqual([], empty['messages'])
        self.assertFalse(empty['hasMore'])

        cursor, seen, events = '0', set(), []
        while True:
            page = sync_user(cursor)
            self.assertLessEqual(len(page['events']), 1)
            if page['events']:
                event = page['events'][0]
                self.assertNotIn(event['eventId'], seen)
                self.assertNotEqual(cursor, event['cursor'])
                seen.add(event['eventId'])
                events.append(event)
                self.assertEqual(event['cursor'], page['nextCursor'])
            else:
                self.assertFalse(page['hasMore'])
                self.assertEqual(cursor, page['nextCursor'])
            cursor = page['nextCursor']
            if not page['hasMore']:
                break
        self.assertTrue(any(event['kind'] == 'membership.changed'
                            and event['subjectId'] == group and event['userId'] == c['id']
                            for event in events))
        self.assertNotEqual('0', cursor)
        empty = sync_user(cursor)
        self.assertEqual([], empty['events'])
        self.assertEqual(cursor, empty['nextCursor'])
        self.assertFalse(empty['hasMore'])
        for result, code in ((sync_user(cursor, actor='bob', expected=400), 'VALIDATION_FAILED'),
                             (sync_user(expected=400, limit=0), 'VALIDATION_FAILED'),
                             (sync_user(expected=426, syncVersion='2.0'), 'PROTOCOL_VERSION_UNSUPPORTED'),
                             (sync_user(actor=None, expected=401), 'AUTH_REQUIRED')):
            self.assertEqual(code, result['error']['code'])
            self.assertNotIn('nextCursor', result)


if __name__ == '__main__':
    own = sorted(name for name in HttpIntegration.__dict__ if name.startswith('test_http_'))
    suite = unittest.TestSuite(HttpIntegration(name) for name in own)
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    sys.exit(0 if result.wasSuccessful() and result.testsRun == 9 and not result.skipped else 1)

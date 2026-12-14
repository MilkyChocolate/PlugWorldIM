"""Real six-service acceptance. Requires Docker Compose and Python websockets.

Creates a unique disposable project; never connects to an existing deployment.
Run inside Linux/WSL with Linux Docker, or Windows with its configured Docker CLI.
"""
import hashlib
import http.client
import importlib.util
import json
import os
import re
from pathlib import Path
import secrets
import socket
import ssl
import subprocess
import sys
import tempfile
import time
import unittest
import uuid

ROOT = Path(__file__).resolve().parents[2]


def load(name, path):
    spec = importlib.util.spec_from_file_location(name, ROOT / path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class DeploymentIntegration(unittest.TestCase):
    @classmethod
    def command(cls, args, check=True, input=None, timeout=360):
        environment = dict(os.environ)
        for key in ('COMPOSE_FILE', 'COMPOSE_PROJECT_NAME', 'COMPOSE_PROFILES', 'COMPOSE_ENV_FILES'):
            environment.pop(key, None)
        environment['PWIM_LOCAL_DIR'] = cls.local.as_posix()
        environment['PWIM_HTTPS_PORT'] = str(cls.port)
        if 'build' in args:
            log = cls.local / ('build-' + uuid.uuid4().hex + '.log')
            log.touch(mode=0o600)
            print('Private build log: ' + str(log), flush=True)
            with log.open('wb') as stream:
                result = subprocess.run(cls.docker + args, stdout=stream, stderr=subprocess.STDOUT,
                                        timeout=timeout, env=environment)
            result.stdout = log.read_bytes()
            result.stderr = b''
        else:
            result = subprocess.run(cls.docker + args, input=input.encode() if input is not None else None,
                                    stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=timeout, env=environment)
        result.stdout = result.stdout.decode('utf-8', errors='replace')
        result.stderr = result.stderr.decode('utf-8', errors='replace')
        if check and result.returncode:
            log = cls.local / ('failure-' + uuid.uuid4().hex + '.log')
            log.write_text(result.stdout + '\n' + result.stderr, encoding='utf-8')
            log.chmod(0o600)
            # Driver/application errors may contain credentials. Keep raw output local only.
            raise AssertionError('Docker operation failed (exit %s): %s; inspect local logs privately'
                                 % (result.returncode, ' '.join(args[:2])) + '; private log: ' + str(log))
        return result

    @classmethod
    def compose(cls, args, **kwargs):
        return cls.command(['compose', '-p', cls.project, '--env-file', str(cls.local / 'compose.env'),
                            '-f', str(ROOT / 'deploy/compose.yaml'), '-f', str(cls.override)] + args, **kwargs)

    @classmethod
    def sql(cls, statement, role='pwim_admin', check=True):
        kind = 'admin' if role == 'pwim_admin' else role.removeprefix('pwim_local_')
        password = (cls.local / 'secrets' / (kind + '-password')).read_text()
        return cls.compose(['exec', '-T', 'postgres', 'sh', '-c',
                            'IFS= read -r PGPASSWORD; export PGPASSWORD; exec psql -X -w -v ON_ERROR_STOP=1 -At -h 127.0.0.1 -U "$1" -d plugworldim',
                            'sh', role], input=password + '\n' + statement, check=check)

    @classmethod
    def wait(cls, predicate, description, seconds=90):
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            if predicate():
                return
            time.sleep(1)
        raise AssertionError('Timed out: ' + description)

    @classmethod
    def request(cls, method, path, body=None, token=None, expected=200):
        connection = http.client.HTTPSConnection('localhost', cls.port, context=cls.context, timeout=15)
        headers = {'Content-Type': 'application/json'}
        if token:
            headers['Authorization'] = 'Bearer ' + token
        try:
            connection.request(method, path, json.dumps(body) if body is not None else None, headers)
            response = connection.getresponse()
            raw = response.read()
            if response.status != expected:
                raise AssertionError('Unexpected HTTP status: %s %s expected %s got %s'
                                     % (method, path.split('?')[0], expected, response.status))
            return json.loads(raw) if raw else None
        finally:
            connection.close()

    @classmethod
    def ready(cls):
        try:
            cls.request('GET', '/v1/users/me', expected=401)
            return True
        except (OSError, http.client.HTTPException, AssertionError):
            return False

    @classmethod
    def setUpClass(cls):
        if not __debug__:
            raise RuntimeError('Assertions must be enabled')
        cls.project = 'pwimintegration' + uuid.uuid4().hex[:16]
        cls.local = Path(tempfile.gettempdir()) / cls.project
        with socket.socket() as sock:
            sock.bind(('127.0.0.1', 0))
            cls.port = sock.getsockname()[1]
        load('prepare_integration', 'deploy/prepare-local.py').prepare(cls.local, cls.port)
        cls.override = cls.local / 'integration.json'
        cls.override.write_text(json.dumps({'services': {
            name: {'image': cls.project + '-java:acceptance'} for name in ('core', 'gateway')
        }}), encoding='utf-8')
        cls.docker = ['docker']
        if os.name == 'nt':
            private_config = cls.local / 'docker-config'
            private_config.mkdir()
            cls.docker += ['--config', str(private_config), '--host', 'npipe:////./pipe/dockerDesktopLinuxEngine']
        cls.command(['info', '--format', '{{.ServerVersion}}'])
        cls.command(['compose', 'version'])
        cls.addClassCleanup(cls.cleanup)
        rendered = json.loads(cls.compose(['config', '--format', 'json']).stdout)
        if rendered['services']['caddy']['ports'][0]['published'] != str(cls.port):
            raise AssertionError('Refusing unexpected published port')
        for role in ('core', 'gateway'):
            mount = rendered['services'][role]['volumes'][0]
            if Path(mount['source']).resolve() != (cls.local / role).resolve():
                raise AssertionError('Refusing unexpected credential mount')
            duration = rendered['services'][role]['stop_grace_period']
            parts = re.findall(r'(\d+(?:\.\d+)?)(ms|h|m|s)', duration)
            valid = ''.join(value + unit for value, unit in parts) == duration
            seconds = sum(float(value) * {'ms': .001, 's': 1, 'm': 60, 'h': 3600}[unit]
                          for value, unit in parts)
            if not valid or seconds < 75:
                raise AssertionError('Acceptance requires stop_grace_period >=75s')
        print('Evidence: unique project=' + cls.project, flush=True)
        # Build the actual production Dockerfiles. Both roles subsequently use this one image.
        cls.compose(['build', 'migrate', 'core'], timeout=1800)
        cls.compose(['up', '-d', '--no-build', 'postgres', 'nats', 'migrate', 'core', 'gateway', 'caddy'], timeout=300)
        cls.wait(lambda: cls.compose(['exec', '-T', 'caddy', 'test', '-f',
                 '/data/caddy/pki/authorities/local/root.crt'], check=False).returncode == 0, 'Caddy public root')
        cls.compose(['cp', 'caddy:/data/caddy/pki/authorities/local/root.crt', str(cls.local / 'root.crt')])
        cls.context = ssl.create_default_context(cafile=str(cls.local / 'root.crt'))
        cls.wait(cls.ready, 'real Gateway/Core readiness')
        cls.client = dict(clientType='DESKTOP', deviceId='integration', protocolVersion='1', clientVersion='acceptance')
        cls.username = 'integration' + secrets.token_hex(8)
        cls.password = secrets.token_urlsafe(30)
        cls.request('POST', '/v1/auth/register', dict(username=cls.username, password=cls.password,
                    displayName='integration'), expected=201)
        cert = ssl.PEM_cert_to_DER_cert((cls.local / 'root.crt').read_text())
        print('Evidence: project=%s public_CA_SHA256=%s' % (cls.project, hashlib.sha256(cert).hexdigest()))

    @classmethod
    def diagnostics(cls):
        # Capture before deleting containers, including when setUpClass/up failed.
        # Raw application/driver output stays private; never include it in public evidence.
        for filename, arguments in (
            ('compose-logs.log', ['logs', '--no-color', '--timestamps']),
            ('compose-state.json', ['ps', '--all', '--format', 'json'])):
            result = cls.compose(arguments, check=False, timeout=60)
            path = cls.local / filename
            path.write_text('exit=%s\n%s\n%s' % (result.returncode, result.stdout, result.stderr), encoding='utf-8')
            path.chmod(0o600)
        ids = cls.command(['ps', '-aq', '--filter', 'label=com.docker.compose.project=' + cls.project]).stdout.split()
        states = []
        for identity in ids:
            result = cls.command(['inspect', '--format', '{{json .State}}', identity], check=False)
            states.append({'containerId': identity, 'exit': result.returncode,
                           'state': result.stdout, 'error': result.stderr})
        path = cls.local / 'container-states.json'
        path.write_text(json.dumps(states, indent=2), encoding='utf-8')
        path.chmod(0o600)
        print('Private container diagnostics: ' + str(cls.local), flush=True)

    @classmethod
    def cleanup(cls):
        diagnostic_error = None
        try:
            cls.diagnostics()
        except Exception as error:
            # Continue owned-resource cleanup but surface the diagnostic failure afterwards.
            diagnostic_error = type(error).__name__
        for kind, listing, expression in (
            ('container', ['ps', '-aq'], '{{index .Config.Labels "com.docker.compose.project"}}'),
            ('volume', ['volume', 'ls', '-q'], '{{index .Labels "com.docker.compose.project"}}'),
            ('network', ['network', 'ls', '-q'], '{{index .Labels "com.docker.compose.project"}}')):
            ids = cls.command(listing + ['--filter', 'label=com.docker.compose.project=' + cls.project]).stdout.split()
            for identity in ids:
                args = ['inspect'] if kind == 'container' else [kind, 'inspect']
                actual = cls.command(args + ['--format', expression, identity]).stdout.strip()
                if actual != cls.project:
                    raise AssertionError('Cleanup ownership mismatch')
        cls.compose(['down', '--volumes', '--remove-orphans'], timeout=180)
        if cls.command(['ps', '-aq', '--filter', 'label=com.docker.compose.project=' + cls.project]).stdout.strip():
            raise AssertionError('Test containers remain')
        print('Cleanup: unique project removed; private configuration remains under TEMP')
        if diagnostic_error:
            raise AssertionError('Container diagnostics failed (%s); owned resources cleaned' % diagnostic_error)

    @classmethod
    def login(cls):
        return cls.request('POST', '/v1/auth/login', dict(username=cls.username, password=cls.password, **cls.client))

    @classmethod
    def revoke(cls):
        identity = cls.login()
        cls.request('POST', '/v1/auth/logout', {}, identity['tokens']['accessToken'], expected=204)
        return identity['session']['sessionId']

    @classmethod
    def pending(cls, session):
        # IDs originate in authenticated responses and must remain canonical UUIDs before SQL interpolation.
        session = str(uuid.UUID(session))
        return int(cls.sql("SELECT count(*) FROM outbox_events WHERE event_type='session.revoked' "
                           "AND aggregate_id='%s' AND published_at IS NULL;" % session).stdout.strip())

    @classmethod
    def published(cls, session):
        session = str(uuid.UUID(session))
        return int(cls.sql("SELECT count(*) FROM outbox_events WHERE event_type='session.revoked' "
                           "AND aggregate_id='%s' AND published_at IS NOT NULL;" % session).stdout.strip())

    @classmethod
    def nats_stats(cls):
        return json.loads(cls.compose(['exec', '-T', 'nats', 'wget', '-qO-',
                                      'http://127.0.0.1:8222/varz']).stdout)

    @classmethod
    def role_health(cls, role):
        cid = cls.compose(['ps', '-q', role]).stdout.strip()
        if not cid:
            return 'missing'
        return cls.command(['inspect', '--format',
                            '{{if .State.Health}}{{.State.Health.Status}}{{else}}missing{{end}}', cid]).stdout.strip()

    @classmethod
    def probe(cls, role, port=None):
        arguments = ['exec', '-T']
        if port is not None:
            arguments += ['-e', 'PWIM_LISTEN_PORT=' + str(port)]
        return cls.compose(arguments + [role, 'java', '-cp', '/app/health-probe', 'HealthProbe'],
                           check=False, timeout=20)

    def test_01_image_schema_and_permissions(self):
        config = json.loads(self.compose(['config', '--format', 'json']).stdout)
        self.assertEqual({'postgres', 'nats', 'migrate', 'core', 'gateway', 'caddy'}, set(config['services']))
        images = []
        for role in ('core', 'gateway'):
            cid = self.compose(['ps', '-q', role]).stdout.strip()
            images.append(self.command(['inspect', '--format', '{{.Image}}', cid]).stdout.strip())
            self.assertFalse(config['services'][role].get('ports'))
            self.assertEqual('service_completed_successfully', config['services'][role]['depends_on']['migrate']['condition'])
        self.assertEqual(images[0], images[1])
        print('Evidence: same Java image=' + images[0])
        self.assertEqual('2', self.sql('SELECT count(*) FROM pwim_migration.history;').stdout.strip())
        self.sql('SELECT count(*) FROM users;', 'pwim_local_core')
        self.sql('SELECT user_id, session_id FROM sessions;', 'pwim_local_gateway')
        self.assertNotEqual(0, self.sql('SELECT password_hash FROM users;', 'pwim_local_gateway', check=False).returncode)
        self.assertNotEqual(0, self.sql('CREATE TABLE forbidden(id integer);', 'pwim_local_core', check=False).returncode)

    def test_02_trusted_https_and_wss(self):
        load('deployment_smoke', 'backend/java/verify-deployment.py').run(self.port, self.context)

    def test_03_automatic_publication(self):
        self.wait(lambda: self.sql("SELECT count(*) FROM outbox_events WHERE event_type='session.revoked' "
                                  "AND published_at IS NULL;").stdout.strip() == '0', 'earlier revocations drained')
        before = self.nats_stats()
        session = self.revoke()
        self.wait(lambda: self.published(session) == 1, 'automatic published_at')
        self.wait(lambda: self.nats_stats()['in_msgs'] > before['in_msgs'] and
                  self.nats_stats()['out_msgs'] > before['out_msgs'], 'automatic NATS traffic')
        after = self.nats_stats()
        print('Evidence: automatic marker=1, NATS in/out deltas=%s/%s' %
              (after['in_msgs'] - before['in_msgs'], after['out_msgs'] - before['out_msgs']))

    def test_04_nats_disconnect_recovery(self):
        self.compose(['stop', 'nats'])
        try:
            session = self.revoke()
            time.sleep(3)
            self.assertEqual(1, self.pending(session))
            self.assertEqual(0, self.published(session))
        finally:
            self.compose(['start', 'nats'])
        # A restarted NATS has reset counters. Positive counters plus this precise DB marker
        # prove recovery publication, whereas a Gateway DB-poll disconnect alone cannot.
        self.wait(lambda: self.published(session) == 1, 'automatic reconnect publication')
        self.wait(lambda: self.nats_stats()['in_msgs'] > 0 and self.nats_stats()['out_msgs'] > 0,
                  'recovered NATS traffic')
        stats = self.nats_stats()
        self.assertGreater(stats['in_msgs'], 0)
        self.assertGreater(stats['out_msgs'], 0)
        print('Evidence: NATS-down pending=1; recovered marker=1 and NATS in/out>0')

    def test_05_normal_stop_and_volume_retention(self):
        ledger = self.sql('SELECT version::text || checksum FROM pwim_migration.history ORDER BY version;').stdout
        cid = self.compose(['ps', '-q', 'core']).stdout.strip()
        self.compose(['stop', 'core'], timeout=120)
        state = json.loads(self.command(['inspect', '--format', '{{json .State}}', cid]).stdout)
        self.assertFalse(state['OOMKilled'])
        self.assertIn(state['ExitCode'], (0, 143), 'SIGKILL/abnormal exit cannot count as orderly termination')
        self.compose(['start', 'core'])
        self.wait(self.ready, 'Core restart')
        session = self.revoke()
        self.wait(lambda: self.published(session) == 1, 'post-restart automatic delivery')
        # Capture counts after the new authenticated operation, then recreate containers only.
        counts = self.sql('SELECT (SELECT count(*) FROM users), (SELECT count(*) FROM conversations), '
                          '(SELECT count(*) FROM outbox_events);').stdout
        self.compose(['down'], timeout=180)
        self.compose(['up', '-d', '--no-build'], timeout=300)
        self.wait(self.ready, 'same-volume recreation')
        self.assertEqual(ledger, self.sql('SELECT version::text || checksum FROM pwim_migration.history ORDER BY version;').stdout)
        self.assertEqual(counts, self.sql('SELECT (SELECT count(*) FROM users), (SELECT count(*) FROM conversations), '
                                        '(SELECT count(*) FROM outbox_events);').stdout)
        self.request('GET', '/v1/users/me', token=self.login()['tokens']['accessToken'])
        print('Evidence: Core exit=%s; retained volumes preserve ledger/business rows and trusted TLS' % state['ExitCode'])

    def test_06_real_probe_database_failure_and_recovery(self):
        for role in ('core', 'gateway'):
            self.wait(lambda: self.role_health(role) == 'healthy', role + ' initial Docker health')
            self.assertEqual(0, self.probe(role).returncode)
            for invalid in ('0', '65536', 'not-a-port', '1'):
                self.assertNotEqual(0, self.probe(role, invalid).returncode,
                                    role + ' accepted an invalid/unavailable probe port')
        try:
            self.compose(['stop', 'postgres'])
            for role in ('core', 'gateway'):
                self.assertNotEqual(0, self.probe(role).returncode, role + ' ignored unavailable database')
            for role in ('core', 'gateway'):
                self.wait(lambda: self.role_health(role) == 'unhealthy', role + ' Docker unhealthy', seconds=120)
        finally:
            self.compose(['start', 'postgres'])
            for role in ('core', 'gateway'):
                self.wait(lambda: self.role_health(role) == 'healthy', role + ' recovered Docker health', seconds=120)
        self.request('GET', '/v1/users/me', token=self.login()['tokens']['accessToken'])
        print('Evidence: two real probes/Docker health reject DB outage, then recover with authenticated HTTPS')

    def test_07_real_gateway_port_override(self):
        override = self.local / 'gateway-port.json'
        override.write_text(json.dumps({'services': {'gateway': {
            'environment': {'PWIM_LISTEN_PORT': '8081'}}}}), encoding='utf-8')
        try:
            self.compose(['-f', str(override), 'up', '-d', '--no-build', '--no-deps', '--force-recreate', 'gateway'])
            self.wait(lambda: self.role_health('gateway') == 'healthy', 'Gateway real port 8081 health')
            self.assertEqual(0, self.probe('gateway').returncode)
            self.assertNotEqual(0, self.probe('gateway', 8080).returncode)
        finally:
            self.compose(['up', '-d', '--no-build', '--no-deps', '--force-recreate', 'gateway'])
            self.wait(lambda: self.role_health('gateway') == 'healthy', 'Gateway restored port 8080 health')
            self.wait(self.ready, 'Caddy route after Gateway recreation')
        self.request('GET', '/v1/users/me', token=self.login()['tokens']['accessToken'])
        print('Evidence: production Gateway runs/probes on 8081; restored 8080 and authenticated HTTPS work')

    def test_08_migration_failure_blocks_roles(self):
        self.compose(['stop', 'core', 'gateway'])
        self.compose(['rm', '-f', 'core', 'gateway', 'migrate'])
        failure = self.local / 'migration-failure.json'
        failure.write_text(json.dumps({'services': {'migrate': {
            'entrypoint': ['python3', '-c', 'raise SystemExit(23)']}}}), encoding='utf-8')
        result = self.compose(['-f', str(failure), 'up', '-d', '--no-build', 'core', 'gateway'], check=False)
        self.assertNotEqual(0, result.returncode)
        cid = self.compose(['ps', '-a', '-q', 'migrate']).stdout.strip()
        self.assertEqual('23', self.command(['inspect', '--format', '{{.State.ExitCode}}', cid]).stdout.strip())
        for role in ('core', 'gateway'):
            for cid in self.compose(['ps', '-a', '-q', role]).stdout.split():
                started = self.command(['inspect', '--format', '{{.State.StartedAt}}', cid]).stdout.strip()
                self.assertTrue(started.startswith('0001-01-01'), role + ' started after failed migration')


if __name__ == '__main__':
    result = unittest.TextTestRunner(verbosity=2).run(unittest.defaultTestLoader.loadTestsFromTestCase(DeploymentIntegration))
    sys.exit(0 if result.wasSuccessful() and result.testsRun == 8 and not result.skipped else 1)

"""PostgreSQL 16 acceptance for the production IM migration bundle.

Every test owns a generated disposable database. This suite is DDL/SQL acceptance,
not Java service, authorization, NATS or HTTP acceptance.
"""
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import re
import subprocess
import time
import unittest
import uuid
import xml.etree.ElementTree as ET

from test_migration_runner import runner

ROOT = Path(__file__).resolve().parents[2]
BUNDLE = ROOT / 'contracts/database/migrations'
IDS = [str(uuid.UUID(int=i)) for i in range(1, 25)]
A, B, C, D, CHAT, GROUP, GROUP2, MESSAGE, REQUEST, EVENT, SESSION = IDS[:11]


def quote(value):
    return "'" + str(value).replace("'", "''") + "'"


class ImMigrationsPostgresTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if os.environ.get('PWIM_TEST_POSTGRES') != '1':
            raise RuntimeError('BLOCKED: set PWIM_TEST_POSTGRES=1 for disposable-database tests')
        cls.admin = dict(os.environ)
        cls.admin.setdefault('PGDATABASE', 'postgres')
        if cls.sql('SHOW server_version_num;', cls.admin).strip()[:2] != '16':
            raise RuntimeError('BLOCKED: PostgreSQL 16 is required')

    @staticmethod
    def sql(statement, env, expected=None):
        command = runner.psql_command()
        command[1:1] = ['-A', '-t', '-v', 'VERBOSITY=verbose']
        p = subprocess.run(command, input=statement, text=True, encoding='utf-8', errors='replace',
                           stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                           env=dict(env, PGCLIENTENCODING='UTF8'), timeout=150)
        if expected is not None:
            if p.returncode == 0 or not re.search(r'ERROR:\s+' + expected + r':', p.stderr):
                raise AssertionError('expected database SQLSTATE ' + expected + ' was not observed')
            return ''
        if p.returncode:
            code = re.search(r'ERROR:\s+([0-9A-Z]{5}):', p.stderr)
            raise AssertionError('test database SQL failed; SQLSTATE=' + (code.group(1) if code else 'unknown'))
        return p.stdout.strip()

    def setUp(self):
        self.database = 'pwim_im_test_' + uuid.uuid4().hex
        self.sql(f'CREATE DATABASE {self.database} TEMPLATE template0;', self.admin)
        self.addCleanup(self.sql, f'DROP DATABASE {self.database} WITH (FORCE);', self.admin)
        self.env = dict(self.admin, PGDATABASE=self.database)

    def query(self, statement, expected=None):
        return self.sql(statement, self.env, expected)

    def migrate(self, target=None, authorization=None):
        runner.execute(runner.build_script(runner.load_bundle(BUNDLE), target, authorization), env=self.env)

    def seed(self, target=None):
        self.migrate(target)
        for number, user in enumerate((A, B, C, D)):
            self.query(f"INSERT INTO users(user_id,username,display_name,password_hash) VALUES('{user}','u{number}','User','test-hash');")
        self.query(self.direct(CHAT))
        self.query(f"INSERT INTO conversation_members(conversation_id,user_id,role) VALUES('{CHAT}','{A}','OWNER'),('{CHAT}','{B}','MEMBER');")

    @staticmethod
    def direct(chat, low=A, high=B):
        return f"INSERT INTO conversations(conversation_id,kind,direct_user_low_id,direct_user_high_id,created_by) VALUES('{chat}','DIRECT','{low}','{high}','{A}');"

    def group(self, chat=GROUP, actor=A, request=REQUEST):
        self.query(f"INSERT INTO conversations(conversation_id,kind,created_by,group_create_request_id) VALUES('{chat}','GROUP','{actor}','{request}');")

    @staticmethod
    def message(message=MESSAGE, request=REQUEST, seq=1, chat=CHAT, sender=A, kind='TEXT', text='hello'):
        return f"INSERT INTO messages(server_message_id,conversation_id,sender_id,request_id,seq,kind,text_body) VALUES('{message}','{chat}','{sender}','{request}',{seq},'{kind}',{quote(text)});"

    @staticmethod
    def outbox(event=EVENT, chat=CHAT, message=MESSAGE):
        return f"INSERT INTO outbox_events(event_id,aggregate_type,aggregate_id,event_type,conversation_id,message_id,payload) VALUES('{event}','message','{message}','message.created','{chat}','{message}','{{}}');"

    @staticmethod
    def receipt(actor=A, operation='CREATE', request=REQUEST, chat=GROUP, targets=None, added=None):
        targets = f"ARRAY['{B}']::uuid[]" if targets is None else targets
        added = f"ARRAY['{A}','{B}']::uuid[]" if added is None else added
        return f"INSERT INTO group_operation_receipts(actor_id,operation,request_id,conversation_id,target_user_ids,added_member_user_ids) VALUES('{actor}','{operation}','{request}','{chat}',{targets},{added});"

    @staticmethod
    def event(kind='friend.changed', subject=CHAT, revision=1):
        return json.dumps({'eventId': EVENT, 'kind': kind, 'subjectId': subject, 'revision': revision})

    def test_empty_apply_repeat_and_only_im_objects(self):
        self.migrate()
        stamp = self.query('SELECT version,checksum,applied_at FROM pwim_migration.history ORDER BY version;')
        self.migrate()
        self.assertEqual(self.query('SELECT version,checksum,applied_at FROM pwim_migration.history ORDER BY version;'), stamp)
        self.assertEqual(self.query("SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE';"), '9')
        self.assertEqual(self.query("SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public';"), '0')

    def test_v1_existing_rows_upgrade_and_group_receipt(self):
        self.seed(1)
        self.query(self.message())
        self.migrate()
        self.group()
        self.query(self.receipt())
        self.assertEqual(self.query('SELECT text_body FROM messages;'), 'hello')
        self.assertEqual(self.query('SELECT operation,cardinality(target_user_ids),cardinality(added_member_user_ids) FROM group_operation_receipts;'), 'CREATE|1|2')

    def test_friend_and_direct_pair_concurrent_uniqueness(self):
        self.seed()
        self.query(f"DELETE FROM conversation_members WHERE conversation_id='{CHAT}'; DELETE FROM conversations WHERE conversation_id='{CHAT}';")
        def create():
            # Canonicalize UUID pair before entering the transaction.
            chat = str(uuid.uuid4())
            statement = 'BEGIN;' + self.direct(chat) + f"INSERT INTO friendships(user_low_id,user_high_id,direct_conversation_id) VALUES('{A}','{B}','{chat}'); COMMIT;"
            try:
                self.query(statement)
                return 'committed'
            except AssertionError as exc:
                self.assertIn('23505', str(exc))
                return 'duplicate'
        with ThreadPoolExecutor(max_workers=2) as pool:
            results = list(pool.map(lambda _: create(), range(2)))
        self.assertEqual(sorted(results), ['committed', 'duplicate'])
        self.assertEqual(self.query('SELECT (SELECT count(*) FROM conversations),(SELECT count(*) FROM friendships);'), '1|1')

    def test_two_friendship_inserts_have_one_winner(self):
        self.seed()
        statement=f"INSERT INTO friendships(user_low_id,user_high_id,direct_conversation_id) VALUES('{A}','{B}','{CHAT}');"
        def create():
            try:
                self.query(statement)
                return 'committed'
            except AssertionError as exc:
                self.assertIn('23505',str(exc))
                return 'duplicate'
        with ThreadPoolExecutor(max_workers=2) as pool:
            self.assertEqual(sorted(pool.map(lambda _:create(),range(2))),['committed','duplicate'])
        self.assertEqual(self.query('SELECT count(*) FROM friendships;'),'1')

    def test_direct_and_friend_pair_shape_and_references(self):
        self.seed()
        for low, high in ((A,A),(B,A)):
            self.query(self.direct(GROUP,low,high), '23514')
            self.query(f"INSERT INTO friendships(user_low_id,user_high_id,direct_conversation_id) VALUES('{low}','{high}','{CHAT}');", '23514')
        self.query(self.direct(GROUP), '23505')
        self.query(f"INSERT INTO friendships(user_low_id,user_high_id,direct_conversation_id) VALUES('{A}','{C}','{CHAT}');", '23503')
        self.query(f"INSERT INTO conversations(conversation_id,kind,created_by) VALUES('{GROUP}','GROUP','{A}');", '23514')
        self.group()
        self.query(f"UPDATE conversations SET direct_user_low_id='{A}' WHERE conversation_id='{GROUP}';", '23514')

    def test_membership_identity_left_state_and_foreign_keys(self):
        self.seed()
        self.query(f"INSERT INTO conversation_members(conversation_id,user_id,role) VALUES('{CHAT}','{A}','MEMBER');", '23505')
        self.query(f"INSERT INTO conversation_members(conversation_id,user_id,role) VALUES('{GROUP}','{A}','MEMBER');", '23503')
        self.query(f"INSERT INTO conversation_members(conversation_id,user_id,role) VALUES('{CHAT}','{IDS[-1]}','MEMBER');", '23503')
        self.query(f"UPDATE conversation_members SET left_at=now() WHERE user_id='{B}';")
        self.assertEqual(self.query('SELECT count(*) FROM conversation_members WHERE left_at IS NULL;'), '1')
        self.query(f"UPDATE conversation_members SET revision=0 WHERE user_id='{A}';", '23514')

    def test_messages_identity_request_and_sequence_constraints(self):
        self.seed()
        self.query(self.message())
        self.query(self.message(message=IDS[12]), '23505')
        self.query(self.message(message=IDS[12],seq=2,sender=B), '23505')
        self.query(self.message(message=IDS[12],request=IDS[13]), '23505')
        self.query(self.message(message=IDS[12],request=IDS[13],seq=0), '23514')
        self.query(self.message(message=IDS[12],request=IDS[13],seq=2,sender=B))
        self.assertEqual(self.query('SELECT count(*) FROM messages;'), '2')
        self.group()
        self.query(self.message(message=IDS[14],chat=GROUP))
        self.assertEqual(self.query('SELECT count(*) FROM messages;'), '3')

    def test_messages_text_domain_and_foreign_keys(self):
        self.seed()
        for text,kind in [('', 'TEXT'),('x'*4097,'TEXT'),('hello','OTHER')]:
            self.query(self.message(text=text,kind=kind), '23514')
        self.query(self.message(sender=IDS[-1]), '23503')
        self.query(self.message(chat=GROUP), '23503')
        self.query(self.message(text='\U0001f600'*4096))
        self.assertEqual(self.query('SELECT char_length(text_body) FROM messages;'), '4096')

    def test_outbox_same_conversation_and_one_created_event(self):
        self.seed()
        self.query(self.message())
        self.group()
        self.query(self.outbox(chat=GROUP), '23503')
        self.query(self.outbox())
        self.query(self.outbox(event=IDS[12]), '23505')
        self.query(f"UPDATE outbox_events SET message_id=NULL WHERE event_id='{EVENT}';", '23514')
        self.query(f"UPDATE outbox_events SET aggregate_id='{IDS[12]}' WHERE event_id='{EVENT}';", '23514')
        self.assertEqual(self.query('SELECT attempts,published_at IS NULL FROM outbox_events;'), '0|t')
        self.assertIn('WHERE (published_at IS NULL)', self.query("SELECT indexdef FROM pg_indexes WHERE indexname='outbox_unpublished';"))

    def test_revocation_payload_nullable_message_and_rotated_session(self):
        self.seed()
        self.query(f"INSERT INTO sessions(user_id,client_type,session_id,session_epoch,refresh_token_hash,status,device_id,expires_at) VALUES('{A}','DESKTOP','{SESSION}',1,'hash','ACTIVE','test',now()+interval '1 day');")
        self.query(f"UPDATE sessions SET session_id='{IDS[12]}',session_epoch=2 WHERE user_id='{A}';")
        payload = json.dumps({'sessionId': SESSION,'reason':'REPLACED'})
        statement = f"INSERT INTO outbox_events(event_id,aggregate_type,aggregate_id,event_type,payload) VALUES('{EVENT}','session','{SESSION}','session.revoked',{quote(payload)});"
        self.query(statement)
        self.query(f"INSERT INTO user_sync_events(user_id,event_type,payload) VALUES('{A}','session.revoked',{quote(payload)});")
        self.assertEqual(self.query('SELECT message_id IS NULL,conversation_id IS NULL,attempts FROM outbox_events;'), 't|t|0')
        self.query(f"UPDATE outbox_events SET attempts=-1 WHERE event_id='{EVENT}';", '23514')
        self.query(f"UPDATE outbox_events SET conversation_id='{CHAT}' WHERE event_id='{EVENT}';", '23514')
        for invalid in ({},{'sessionId':SESSION},{'sessionId':SESSION,'reason':'UNKNOWN'},{'sessionId':A,'reason':'REPLACED'},{'sessionId':SESSION,'reason':'REPLACED','extra':1}):
            self.query(f"UPDATE outbox_events SET payload={quote(json.dumps(invalid))} WHERE event_id='{EVENT}';", '23514')
        # Same SQL contract as the published RevocationDeliveryMapper: claiming
        # does not count failures; successful marking increments within its tx.
        self.assertEqual(self.query("BEGIN; SELECT event_id FROM outbox_events WHERE published_at IS NULL AND event_type='session.revoked' AND aggregate_type='session' ORDER BY created_at,event_id LIMIT 32 FOR UPDATE SKIP LOCKED; COMMIT;"), EVENT)
        self.query(f"BEGIN; UPDATE outbox_events SET published_at=clock_timestamp(),attempts=attempts+1 WHERE event_id='{EVENT}'; ROLLBACK;")
        self.assertEqual(self.query('SELECT attempts,published_at IS NULL FROM outbox_events;'), '0|t')
        self.query(f"UPDATE outbox_events SET published_at=clock_timestamp(),attempts=attempts+1 WHERE event_id='{EVENT}' AND published_at IS NULL AND event_type='session.revoked' AND aggregate_type='session';")
        self.assertEqual(self.query('SELECT attempts,published_at IS NOT NULL FROM outbox_events;'), '1|t')

    def test_user_events_identity_payload_enum_and_primary_key(self):
        self.seed()
        for kind in ('friend.changed','conversation.changed','membership.changed'):
            self.query(f"INSERT INTO user_sync_events(user_id,event_type,payload) VALUES('{A}','{kind}',{quote(self.event(kind))});")
        self.assertEqual(self.query('SELECT count(DISTINCT cursor_id),count(*) FROM user_sync_events;'), '3|3')
        self.query(f"INSERT INTO user_sync_events(user_id,cursor_id,event_type,payload) VALUES('{A}',50,'friend.changed',{quote(self.event())});", '428C9')
        self.query(f"INSERT INTO user_sync_events(user_id,event_type,payload) VALUES('{A}','plugin.changed','{{}}');", '23514')
        for payload in ('{}', self.event(revision=0),self.event(revision='1'),self.event(revision=9223372036854775808),self.event(kind='conversation.changed')):
            self.query(f"INSERT INTO user_sync_events(user_id,event_type,payload) VALUES('{A}','friend.changed',{quote(payload)});", '23514')
        self.query(f"INSERT INTO user_sync_events(user_id,cursor_id,event_type,payload) OVERRIDING SYSTEM VALUE VALUES('{A}',0,'friend.changed',{quote(self.event())});", '23514')
        cursor=self.query('SELECT min(cursor_id) FROM user_sync_events;')
        self.query(f"INSERT INTO user_sync_events(user_id,cursor_id,event_type,payload) OVERRIDING SYSTEM VALUE VALUES('{A}',{cursor},'friend.changed',{quote(self.event())});", '23505')
        self.query(f"INSERT INTO user_sync_events(user_id,cursor_id,event_type,payload) OVERRIDING SYSTEM VALUE VALUES('{B}',{cursor},'friend.changed',{quote(self.event())});")

    def test_group_receipt_create_and_add_identity_boundaries(self):
        self.seed()
        self.group()
        self.group(GROUP2,request=IDS[12])
        self.query(self.receipt())
        self.query(self.receipt(chat=GROUP2), '23505')
        self.query(self.receipt(actor=C,chat=GROUP2,added=f"ARRAY['{B}','{C}']::uuid[]"))
        add=self.receipt(operation='ADD',request=IDS[13],added="ARRAY[]::uuid[]")
        self.query(add)
        self.query(add, '23505')
        self.query(self.receipt(operation='ADD',request=IDS[13],chat=GROUP2,added="ARRAY[]::uuid[]"))
        self.assertEqual(self.query('SELECT count(*) FROM group_operation_receipts;'), '4')

    def test_group_receipt_array_shape_members_and_references(self):
        self.seed()
        self.group()
        for targets,added in [("ARRAY[]::uuid[]","ARRAY[]::uuid[]"),("ARRAY[NULL]::uuid[]","ARRAY[]::uuid[]"),(f"ARRAY['{A}']::uuid[]","ARRAY[]::uuid[]"),(f"ARRAY['{B}']::uuid[]",f"ARRAY['{C}']::uuid[]"),(f"'[0:0]={{{B}}}'::uuid[]","ARRAY[]::uuid[]")]:
            self.query(self.receipt(operation='ADD',targets=targets,added=added), '23514')
        self.query(self.receipt(chat=GROUP2), '23503')
        self.query(self.receipt(actor=IDS[-1],added=f"ARRAY['{B}','{IDS[-1]}']::uuid[]"), '23503')
        # Ordering and deduplication are business obligations, not DDL claims.
        self.query(self.receipt(operation='ADD',targets=f"ARRAY['{C}','{B}','{B}']::uuid[]",added="ARRAY[]::uuid[]"))

    def test_empty_controlled_rollback_and_reupgrade(self):
        self.migrate()
        with self.assertRaises(runner.MigrationError):
            self.migrate(0)
        self.migrate(0,2)
        self.assertEqual(self.query('SELECT count(*) FROM pwim_migration.history;'), '0')
        self.assertEqual(self.query("SELECT count(*) FROM information_schema.tables WHERE table_schema='public';"), '0')
        self.migrate()
        self.assertEqual(self.query('SELECT max(version) FROM pwim_migration.history;'), '2')

    def test_v2_empty_receipt_rollback_preserves_v1_data(self):
        self.seed()
        self.query(self.message())
        self.migrate(1,2)
        self.assertEqual(self.query('SELECT text_body FROM messages;'), 'hello')
        self.assertEqual(self.query("SELECT to_regclass('public.group_operation_receipts') IS NULL;"), 't')
        self.migrate()
        self.assertEqual(self.query('SELECT count(*) FROM group_operation_receipts;'), '0')

    def test_populated_receipts_refuse_rollback_atomically(self):
        self.seed()
        self.group()
        self.query(self.receipt())
        with self.assertRaisesRegex(runner.MigrationError,'PWIM_ROLLBACK_PRECONDITION'):
            self.migrate(1,2)
        self.assertEqual(self.query('SELECT count(*) FROM group_operation_receipts;'), '1')
        self.assertEqual(self.query('SELECT max(version) FROM pwim_migration.history;'), '2')

    def test_each_v1_table_is_named_in_loss_precondition_and_data_blocks(self):
        manifest=json.loads((BUNDLE/'manifest.json').read_text())
        condition=manifest['migrations'][0]['rollback']['precondition']
        for table in ('users','sessions','conversations','friendships','conversation_members','messages','outbox_events','user_sync_events'):
            self.assertIn('NOT EXISTS (SELECT 1 FROM public.'+table+')',condition)
        self.seed()
        with self.assertRaisesRegex(runner.MigrationError,'PWIM_ROLLBACK_PRECONDITION'):
            self.migrate(0,2)
        # The attempted v2 down is rolled back along with failed v1 down.
        self.assertEqual(self.query("SELECT to_regclass('public.group_operation_receipts') IS NOT NULL;"), 't')
        self.assertEqual(self.query('SELECT count(*) FROM users;'), '4')

    def test_revocation_outbox_alone_prevents_destructive_rollback(self):
        self.migrate()
        payload=json.dumps({'sessionId':SESSION,'reason':'REVOKED'})
        self.query(f"INSERT INTO outbox_events(event_id,aggregate_type,aggregate_id,event_type,payload) VALUES('{EVENT}','session','{SESSION}','session.revoked',{quote(payload)});")
        self.assertEqual(self.query('SELECT count(*) FROM users;'),'0')
        with self.assertRaisesRegex(runner.MigrationError,'PWIM_ROLLBACK_PRECONDITION'):
            self.migrate(0,2)
        self.assertEqual(self.query('SELECT count(*) FROM outbox_events;'),'1')
        self.assertEqual(self.query('SELECT max(version) FROM pwim_migration.history;'),'2')

    def test_message_transaction_outbox_failure_restores_sequence(self):
        self.seed()
        # A real constraint failure aborts all writes in this transaction.
        self.query('BEGIN;'+f"UPDATE conversations SET next_seq=next_seq+1 WHERE conversation_id='{CHAT}';"+self.message()+self.outbox(chat=GROUP)+'COMMIT;', '23503')
        self.assertEqual(self.query(f"SELECT next_seq,(SELECT count(*) FROM messages),(SELECT count(*) FROM outbox_events) FROM conversations WHERE conversation_id='{CHAT}';"), '1|0|0')
        self.query('BEGIN;'+f"UPDATE conversations SET next_seq=next_seq+1 WHERE conversation_id='{CHAT}';"+self.message()+self.outbox()+'COMMIT;')
        self.assertEqual(self.query('SELECT count(*) FROM messages;'), '1')

    def test_current_auth_and_gateway_mapper_sql_on_formal_schema(self):
        self.migrate()
        path=ROOT/'backend/java/src/main/resources/mappers'
        def statement(relative, name, values):
            tree=ET.parse(path/relative).getroot()
            node=next(x for x in tree if x.get('id')==name)
            text=node.text or ''
            for child in node:
                self.assertEqual(child.tag,'include')
                fragment=next(x for x in tree if x.tag=='sql' and x.get('id')==child.get('refid'))
                text+=''.join(fragment.itertext())+(child.tail or '')
            return re.sub(r'#\{(\w+)\}',lambda m:quote(values[m.group(1)]),text)+';'
        user={'userId':A,'username':'formal-user','displayName':'Formal','passwordHash':'test-hash'}
        self.query(statement('core/UserMapper.xml','insert',user))
        self.assertEqual(self.query(statement('core/UserMapper.xml','findById',user)),A+'|formal-user|Formal')
        slot=dict(user,clientType='DESKTOP',sessionId=SESSION,sessionEpoch=1,refreshTokenHash='refresh-one',deviceId='test',expiresAt='2099-01-01T00:00:00Z')
        self.query(statement('core/SessionMapper.xml','replace',slot))
        self.assertIn(SESSION,self.query(statement('gateway/GatewaySessionMapper.xml','findSlot',slot)))
        self.query(statement('core/SessionMapper.xml','rotate',dict(slot,hash='refresh-two')))
        self.assertIn('refresh-two',self.query(statement('core/SessionMapper.xml','lockRefresh',{'hash':'refresh-two'})))
        replacement=dict(slot,sessionId=IDS[12],sessionEpoch=2,refreshTokenHash='refresh-three')
        self.query(statement('core/SessionMapper.xml','replace',replacement))
        self.assertIn(IDS[12],self.query(statement('gateway/GatewaySessionMapper.xml','findSlot',replacement)))
        self.query(statement('core/SessionMapper.xml','revoke',replacement))
        self.assertEqual(self.query('SELECT status,refresh_token_hash IS NULL FROM sessions;'),'REVOKED|t')
        payload=json.dumps({'sessionId':SESSION,'reason':'LOGOUT'})
        self.query(f"INSERT INTO user_sync_events(user_id,event_type,payload) VALUES('{A}','session.revoked',{quote(payload)});")
        self.assertEqual(self.query(statement('gateway/GatewaySessionMapper.xml','findRevocationReason',slot)),'LOGOUT')

    def test_session_slot_identity_epoch_refresh_uniqueness(self):
        self.seed()
        insert=f"INSERT INTO sessions(user_id,client_type,session_id,session_epoch,refresh_token_hash,status,device_id,expires_at) VALUES('{A}','DESKTOP','{SESSION}',1,'refresh','ACTIVE','test',now());"
        self.query(insert)
        self.query(insert.replace(A,B).replace(SESSION,IDS[12]),'23505')
        self.query(f"UPDATE sessions SET session_epoch=0;",'23514')
        self.query('UPDATE sessions SET refresh_token_hash=NULL;','23514')
        self.query("UPDATE sessions SET status='REVOKED',refresh_token_hash=NULL;")
        self.query(insert.replace(A,B).replace(SESSION,IDS[12]))
        self.assertEqual(self.query('SELECT count(*) FROM sessions;'),'2')

    def test_user_lock_serializes_cursor_allocation_and_reader_prefix(self):
        self.seed()
        command=runner.psql_command()
        command[1:1]=['-A','-t']
        locker=subprocess.Popen(command,stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.PIPE,
                                text=True,encoding='utf-8',env=dict(self.env,PGCLIENTENCODING='UTF8'))
        def cleanup():
            if locker.poll() is None:
                locker.kill()
            locker.wait(timeout=10)
            for stream in (locker.stdin,locker.stdout,locker.stderr):
                if stream is not None and not stream.closed:
                    stream.close()
        self.addCleanup(cleanup)
        locker.stdin.write(f"BEGIN; SELECT user_id FROM users WHERE user_id='{A}' FOR UPDATE;\n")
        locker.stdin.flush()
        self.assertEqual(locker.stdout.readline().strip(),A)
        writer='BEGIN;'+f"SELECT user_id FROM users WHERE user_id='{A}' FOR UPDATE; INSERT INTO user_sync_events(user_id,event_type,payload) VALUES('{A}','friend.changed',{quote(self.event())}); COMMIT;"
        reader='BEGIN;'+f"SELECT user_id FROM users WHERE user_id='{A}' FOR UPDATE; SELECT count(*) FROM user_sync_events WHERE user_id='{A}'; COMMIT;"
        with ThreadPoolExecutor(max_workers=2) as pool:
            calls=[pool.submit(self.query,statement) for statement in (writer,reader)]
            try:
                deadline=time.monotonic()+10
                while self.query(f"SELECT count(*) FROM pg_stat_activity WHERE datname='{self.database}' AND cardinality(pg_blocking_pids(pid))>0;")!='2':
                    self.assertLess(time.monotonic(),deadline,'both transactions must queue on user lock')
                    time.sleep(.025)
            finally:
                locker.stdin.write('COMMIT;\n')
                locker.stdin.close()
            results=[call.result(timeout=15) for call in calls]
            self.assertIn(results[1],(A+'\n0',A+'\n1'))
        # Both lock users before allocating/reading; lock acquisition order is
        # deliberately unspecified, so reader may see 0 or 1, never a partial tx.
        self.assertEqual(self.query('SELECT count(*) FROM user_sync_events;'),'1')


if __name__ == '__main__':
    unittest.main()

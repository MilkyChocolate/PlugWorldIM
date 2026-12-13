"""Real LOGIN authorization checks, each owning a generated database and three roles."""
import base64
import hashlib
import hmac
import importlib.util
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import unittest
import uuid
import xml.etree.ElementTree as ET

from test_migration_runner import runner

ROOT = Path(__file__).resolve().parents[2]
ENTRY = ROOT / 'contracts/database/provision_roles.py'
spec = importlib.util.spec_from_file_location('provision_roles', ENTRY)
roles = importlib.util.module_from_spec(spec)
spec.loader.exec_module(roles)
USER = '00000000-0000-0000-0000-000000000001'
SESSION = '00000000-0000-0000-0000-000000000002'
EVENT = '00000000-0000-0000-0000-000000000003'


class DatabasePermissionsPostgresTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if os.environ.get('PWIM_TEST_POSTGRES') != '1':
            raise RuntimeError('BLOCKED: set PWIM_TEST_POSTGRES=1 for disposable database/role tests')
        cls.admin = dict(os.environ)
        cls.admin.setdefault('PGDATABASE', 'postgres')
        if cls.sql('SHOW server_version_num;', cls.admin)[:2] != '16':
            raise RuntimeError('BLOCKED: PostgreSQL 16 is required')

    @staticmethod
    def sql(statement, env, expected=None):
        command = runner.psql_command()
        command[1:1] = ['-A', '-t', '-w', '-v', 'VERBOSITY=verbose']
        p = subprocess.run(command, input=statement, text=True, encoding='utf-8', errors='replace',
                           stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                           env=dict(env, PGCLIENTENCODING='UTF8'), timeout=120)
        if expected is not None:
            if p.returncode == 0 or not re.search(r'ERROR:\s+' + expected + ':', p.stderr):
                raise AssertionError('expected authorization SQLSTATE ' + expected + ' not observed')
            return ''
        if p.returncode:
            code = re.search(r'ERROR:\s+([0-9A-Z]{5}):', p.stderr)
            raise AssertionError('isolated SQL failed: ' + (code.group(1) if code else 'connection'))
        return p.stdout.strip()

    def setUp(self):
        token = uuid.uuid4().hex[:16]
        self.database = 'pwim_perm_test_' + token
        self.prefix = 'pwim_t' + token
        self.names = {k: self.prefix + '_' + k for k in roles.KINDS}
        self.env = dict(self.admin, PGDATABASE=self.database)
        for kind in roles.KINDS:
            self.env['PWIM_' + kind.upper() + '_PASSWORD'] = 'test-only-' + uuid.uuid4().hex
        self.sql('CREATE DATABASE ' + self.database + ' TEMPLATE template0;', self.admin)
        self.addCleanup(self.cleanup)
        self.provision('bootstrap')
        self.migrate()
        self.provision('grant')

    def cleanup(self):
        self.sql('DROP DATABASE ' + self.database + ' WITH (FORCE);', self.admin)
        for name in self.names.values():
            self.sql('DROP ROLE IF EXISTS ' + name + ';', self.admin)

    def identity(self, kind):
        env = dict(self.env, PGUSER=self.names[kind], PGPASSWORD=self.env['PWIM_' + kind.upper() + '_PASSWORD'])
        env.pop('PGSERVICE', None)
        env.pop('PGOPTIONS', None)
        return env

    def query(self, statement, kind=None, expected=None):
        return self.sql(statement, self.identity(kind) if kind else self.env, expected)

    def provision(self, stage, success=True, env=None):
        result = subprocess.run([sys.executable, str(ENTRY), stage, '--confirm-database', self.database,
                                 '--role-prefix', self.prefix], env=env or self.env, text=True,
                                stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=120)
        self.assertEqual(result.returncode == 0, success, 'unexpected provisioning outcome (SQL and secrets suppressed)')
        for kind in roles.KINDS:
            self.assertNotIn(self.env['PWIM_' + kind.upper() + '_PASSWORD'], result.stdout + result.stderr)
        return result

    def migrate(self):
        runner.execute(runner.build_script(runner.load_bundle(ROOT / 'contracts/database/migrations'), None, None),
                       env=self.identity('migrator'))

    @staticmethod
    def mapper(filename, operation, parameters):
        tree = ET.parse(ROOT / 'backend/java/src/main/resources/mappers' / filename).getroot()
        node = next(n for n in tree if n.tag in ('select', 'insert', 'update', 'delete') and n.attrib.get('id') == operation)
        fragments = {n.attrib['id']: n for n in tree if n.tag == 'sql'}
        def expand(n):
            value = n.text or ''
            for child in n:
                value += expand(fragments[child.attrib['refid']]) if child.tag == 'include' else expand(child)
                value += child.tail or ''
            return value
        return re.sub(r'#\{(\w+)\}', lambda m: parameters[m.group(1)], expand(node)) + ';'

    def seed(self):
        self.query(f"INSERT INTO users(user_id,username,display_name,password_hash) VALUES('{USER}','alice','Alice','synthetic-hash');", 'core')
        self.query(f"INSERT INTO sessions(user_id,client_type,session_id,session_epoch,refresh_token_hash,status,device_id,expires_at) VALUES('{USER}','DESKTOP','{SESSION}',1,'synthetic-refresh','ACTIVE','test-device',now()+interval '1 day');", 'core')
        self.query(f"INSERT INTO user_sync_events(user_id,event_type,payload) VALUES('{USER}','session.revoked','{{\"sessionId\":\"{SESSION}\",\"reason\":\"LOGOUT\"}}');", 'core')

    def test_real_logins_and_reentry(self):
        for kind in roles.KINDS:
            name = self.names[kind]
            self.assertEqual(self.query('SELECT session_user,current_user;', kind), name + '|' + name)
        self.provision('bootstrap')
        self.migrate()
        self.provision('grant')
        self.assertEqual(self.query('SELECT count(*) FROM pwim_migration.history;', 'migrator'), '2')

    def test_gateway_executes_current_production_mapper_queries(self):
        self.seed()
        params = dict(userId=roles.literal(USER), clientType="'DESKTOP'", sessionId=roles.literal(SESSION))
        slot = self.query(self.mapper('gateway/GatewaySessionMapper.xml', 'findSlot', params), 'gateway')
        self.assertIn(SESSION + '|DESKTOP|1|ACTIVE|', slot)
        self.assertEqual(self.query(self.mapper('gateway/GatewaySessionMapper.xml', 'findRevocationReason', params), 'gateway'), 'LOGOUT')

    def test_gateway_rejects_credentials_star_other_tables_and_writes(self):
        self.seed()
        for statement in ('SELECT password_hash FROM users;', 'SELECT refresh_token_hash FROM sessions;',
                          'SELECT * FROM sessions;', 'SELECT * FROM user_sync_events;',
                          'SELECT device_id FROM sessions;', 'SELECT * FROM messages;',
                          'UPDATE sessions SET status=\'REVOKED\';', 'DELETE FROM user_sync_events;',
                          'INSERT INTO users(user_id) VALUES(NULL);', 'TRUNCATE sessions;',
                          'SELECT nextval(\'user_sync_events_cursor_id_seq\');'):
            with self.subTest(statement=statement):
                self.query(statement, 'gateway', '42501')

    def test_core_real_user_mapper_commit_and_rollback(self):
        params = dict(userId=roles.literal(USER), username="'alice'", displayName="'Alice'", passwordHash="'synthetic-hash'")
        insert = self.mapper('core/UserMapper.xml', 'insert', params)
        self.query('BEGIN;' + insert + 'ROLLBACK;', 'core')
        self.assertEqual(self.query('SELECT count(*) FROM users;', 'core'), '0')
        self.query('BEGIN;' + insert + 'COMMIT;', 'core')
        self.assertIn('Alice', self.query(self.mapper('core/UserMapper.xml', 'findById', params), 'core'))
        self.assertEqual(self.query(self.mapper('core/UserMapper.xml', 'credentials', params), 'core'), USER + '|synthetic-hash')
        self.query('BEGIN;' + self.mapper('core/UserMapper.xml', 'lockUser', params) + 'COMMIT;', 'core')

    def test_core_session_mapper_and_identity_sequence(self):
        self.seed()
        params = dict(userId=roles.literal(USER), clientType="'DESKTOP'", sessionId=roles.literal(SESSION),
                      sessionEpoch='2', refreshTokenHash="'replacement-refresh'", deviceId="'test-device'",
                      expiresAt="now()+interval '1 day'", hash="'rotated-refresh'")
        self.query('BEGIN;' + self.mapper('core/SessionMapper.xml', 'replace', params) + 'COMMIT;', 'core')
        self.query('BEGIN;' + self.mapper('core/SessionMapper.xml', 'rotate', params) + 'COMMIT;', 'core')
        self.assertIn(SESSION, self.query(self.mapper('core/SessionMapper.xml', 'findSlot', params), 'core'))
        self.assertIn('rotated-refresh', self.query('BEGIN;' + self.mapper('core/SessionMapper.xml', 'lockRefresh', params) + 'COMMIT;', 'core'))
        self.query('BEGIN;' + self.mapper('core/SessionMapper.xml', 'revoke', params) + 'COMMIT;', 'core')
        self.assertEqual(self.query('SELECT session_epoch,status,refresh_token_hash IS NULL FROM sessions;', 'core'), '2|REVOKED|t')
        self.assertEqual(self.query('SELECT count(*) FROM user_sync_events;', 'core'), '1')
        self.query("SELECT setval('user_sync_events_cursor_id_seq',999);", 'core', '42501')
        self.query('ALTER SEQUENCE user_sync_events_cursor_id_seq RESTART;', 'core', '42501')

    def test_core_outbox_mapper_transactions_and_gateway_denial(self):
        self.query(f"INSERT INTO users(user_id,username,display_name,password_hash) VALUES('{USER}','alice','Alice','synthetic-hash');", 'core')
        params = dict(userId=roles.literal(USER), sessionId=roles.literal(SESSION),
                      eventId=roles.literal(EVENT), reason="'LOGOUT'")
        insert_outbox = self.mapper('core/OutboxMapper.xml', 'insertRevocation', params)
        insert_user_event = self.mapper('core/OutboxMapper.xml', 'insertUserRevocation', params)
        lock_pending = self.mapper('core/RevocationDeliveryMapper.xml', 'lockPending', {})
        mark_published = self.mapper('core/RevocationDeliveryMapper.xml', 'markPublished', params)
        counts = 'SELECT (SELECT count(*) FROM outbox_events),(SELECT count(*) FROM user_sync_events);'

        self.query('BEGIN;' + insert_outbox + insert_user_event + 'ROLLBACK;', 'core')
        self.assertEqual(self.query(counts, 'core'), '0|0')
        self.query('BEGIN;' + insert_outbox + insert_user_event + 'COMMIT;', 'core')
        self.assertEqual(self.query(counts, 'core'), '1|1')

        pending = self.query('BEGIN;' + lock_pending + mark_published + 'ROLLBACK;', 'core')
        self.assertIn(EVENT + '|', pending)
        self.assertIn(SESSION, pending)
        self.assertIn('LOGOUT', pending)
        self.assertEqual(self.query('SELECT published_at IS NULL,attempts FROM outbox_events;', 'core'), 't|0')
        pending = self.query('BEGIN;' + lock_pending + mark_published + 'COMMIT;', 'core')
        self.assertIn(EVENT + '|', pending)
        self.assertEqual(self.query('SELECT published_at IS NOT NULL,attempts FROM outbox_events;', 'core'), 't|1')
        self.assertEqual(self.query('BEGIN;' + lock_pending + 'COMMIT;', 'core'), '')

        for operation, statement in (('insertRevocation', insert_outbox), ('insertUserRevocation', insert_user_event),
                                     ('lockPending', lock_pending), ('markPublished', mark_published)):
            with self.subTest(operation=operation):
                self.query(statement, 'gateway', '42501')

    def test_applications_cannot_ddl_ledger_roles_or_change_identity(self):
        for kind in ('core', 'gateway'):
            for statement in ('CREATE TABLE public.permission_probe(id int);', 'CREATE SCHEMA permission_probe;',
                              'CREATE TEMP TABLE permission_probe(id int);',
                              'SELECT * FROM pwim_migration.history;', 'DELETE FROM pwim_migration.history;',
                              'ALTER TABLE users ADD COLUMN permission_probe int;', 'DROP TABLE users;',
                              'CREATE ROLE permission_probe;', 'SET ROLE ' + self.names['migrator'] + ';',
                              'SET SESSION AUTHORIZATION ' + self.admin['PGUSER'] + ';'):
                with self.subTest(kind=kind, statement=statement):
                    self.query(statement, kind, '42501')

    def test_migrator_owns_ddl_and_ledger_without_database_or_role_admin(self):
        self.query('CREATE TABLE public.permission_probe(id int); DROP TABLE public.permission_probe;', 'migrator')
        self.query('CREATE ROLE permission_probe;', 'migrator', '42501')
        self.query('CREATE DATABASE permission_probe;', 'migrator', '42501')
        self.assertEqual(self.query("SELECT DISTINCT pg_get_userbyid(relowner) FROM pg_class WHERE oid='users'::regclass;"), self.names['migrator'])
        for kind in ('core', 'gateway'):
            self.assertEqual(self.query("SELECT has_database_privilege(current_user,current_database(),'CREATE'),has_database_privilege(current_user,current_database(),'TEMP');", kind), 'f|f')

    def test_repeat_grant_removes_table_and_column_overgrants(self):
        self.seed()
        gateway = self.names['gateway']
        self.query(f'GRANT SELECT,UPDATE ON sessions TO {gateway}; GRANT SELECT (password_hash) ON users TO {gateway}; GRANT USAGE ON SCHEMA pwim_migration TO {gateway}; GRANT SELECT ON pwim_migration.history TO {gateway};')
        self.assertEqual(self.query('SELECT password_hash FROM users;', 'gateway'), 'synthetic-hash')
        self.provision('grant')
        for statement in ('SELECT password_hash FROM users;', 'SELECT * FROM sessions;', 'SELECT * FROM pwim_migration.history;'):
            self.query(statement, 'gateway', '42501')

    def test_schema_scoped_default_grants_are_removed(self):
        owner, gateway = self.names['migrator'], self.names['gateway']
        self.query(f'ALTER DEFAULT PRIVILEGES FOR ROLE {owner} IN SCHEMA public GRANT SELECT ON TABLES TO {gateway}; ALTER DEFAULT PRIVILEGES FOR ROLE {owner} IN SCHEMA pwim_migration GRANT SELECT ON TABLES TO {gateway};')
        self.provision('grant')
        self.query('CREATE TABLE public.permission_probe(id int); CREATE TABLE pwim_migration.permission_probe(id int);', 'migrator')
        self.query('SELECT * FROM public.permission_probe;', 'gateway', '42501')
        self.query('SELECT * FROM pwim_migration.permission_probe;', 'gateway', '42501')

    def test_future_tables_do_not_automatically_grant_either_application(self):
        self.query('CREATE TABLE public.permission_probe(id int);', 'migrator')
        for kind in ('core', 'gateway'):
            self.query('SELECT * FROM permission_probe;', kind, '42501')

    def test_unsafe_role_attributes_and_membership_are_rejected_atomically(self):
        core, gateway = self.names['core'], self.names['gateway']
        self.query(f'ALTER ROLE {core} CREATEDB; GRANT CREATE ON SCHEMA public TO {gateway};')
        self.provision('grant', False)
        self.assertEqual(self.query("SELECT has_schema_privilege(current_user,'public','CREATE');", 'gateway'), 't')
        self.query(f'ALTER ROLE {core} NOCREATEDB; GRANT {core} TO {gateway};')
        self.provision('bootstrap', False)
        self.query(f'REVOKE {core} FROM {gateway};')
        self.provision('grant')
        self.assertEqual(self.query("SELECT has_schema_privilege(current_user,'public','CREATE');", 'gateway'), 'f')

    def test_application_owned_objects_are_rejected(self):
        self.query('CREATE TABLE public.permission_probe(id int); ALTER TABLE public.permission_probe OWNER TO ' + self.names['core'] + ';')
        self.provision('grant', False)

    def test_unknown_schema_grantee_is_rejected_without_rewriting_acl(self):
        # A generated fourth role belongs exclusively to this test, too.
        extra = self.prefix + '_extra'
        self.sql('CREATE ROLE ' + extra + ';', self.admin)
        try:
            self.query(f'GRANT USAGE,CREATE ON SCHEMA public TO {extra};')
            self.provision('grant', False)
            self.assertEqual(self.query(f"SELECT has_schema_privilege('{extra}','public','CREATE');"), 't')
            self.query(f'REVOKE ALL ON SCHEMA public FROM {extra};')
        finally:
            self.query(f'REVOKE ALL ON SCHEMA public FROM {extra};')
            self.sql('DROP ROLE ' + extra + ';', self.admin)

    def test_wrong_owner_and_unknown_object_prevent_grants(self):
        self.query('ALTER TABLE users OWNER TO ' + self.admin['PGUSER'] + ';')
        self.provision('grant', False)
        self.query('ALTER TABLE users OWNER TO ' + self.names['migrator'] + ';')
        self.query('CREATE TABLE public.permission_probe(id int);', 'migrator')
        self.provision('grant', False)

    def test_password_sources_and_scram_verifier(self):
        value = "synthetic-password-'-$-\\-safe"
        verifier = roles.verifier(value)
        algorithm, settings, keys = verifier.split('$')
        iterations, salt = settings.split(':')
        stored, server = map(base64.b64decode, keys.split(':'))
        salted = hashlib.pbkdf2_hmac('sha256', value.encode(), base64.b64decode(salt), int(iterations))
        self.assertEqual(algorithm, 'SCRAM-SHA-256')
        self.assertEqual(stored, hashlib.sha256(hmac.new(salted, b'Client Key', 'sha256').digest()).digest())
        self.assertEqual(server, hmac.new(salted, b'Server Key', 'sha256').digest())
        env = dict(self.env)
        env.pop('PWIM_CORE_PASSWORD')
        self.provision('bootstrap', False, env)
        with tempfile.TemporaryDirectory(prefix='pwim_permission_secret_') as directory:
            filename = Path(directory) / 'password.txt'
            filename.write_text(value + '\n', encoding='utf-8')
            env['PWIM_CORE_PASSWORD_FILE'] = str(filename)
            self.provision('bootstrap', True, env)
            stored = self.query("SELECT rolpassword FROM pg_authid WHERE rolname=" + roles.literal(self.names['core']) + ';')
            self.assertTrue(stored.startswith('SCRAM-SHA-256$'))

    def test_target_mismatch_missing_psql_and_non_admin_fail_safely(self):
        for overrides in ({'PGDATABASE': 'postgres'}, {'PGSERVICE': 'untrusted'}, {'PSQL': 'nonexistent_pwim_psql'},
                          {'PGUSER': self.names['core']}):
            self.provision('bootstrap', False, dict(self.env, **overrides))
        for database, prefix in ((self.database, 'postgres'), (self.database, 'pwim_x;DROP'), ('postgres', self.prefix)):
            with self.assertRaises(ValueError):
                roles.build_script('bootstrap', database, prefix, self.env)

    def test_bootstrap_refuses_unmanaged_roles_and_nonempty_database(self):
        database = 'pwim_perm_test_' + uuid.uuid4().hex[:16]
        prefix = 'pwim_t' + uuid.uuid4().hex[:16]
        env = dict(self.env, PGDATABASE=database)
        self.sql('CREATE DATABASE ' + database + ' TEMPLATE template0;', self.admin)
        name = prefix + '_core'
        def attempt():
            p = subprocess.run([sys.executable, str(ENTRY), 'bootstrap', '--confirm-database', database,
                                '--role-prefix', prefix], env=env, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=120)
            self.assertNotEqual(p.returncode, 0)
            self.assertEqual(self.sql("SELECT count(*) FROM pg_roles WHERE rolname=" + roles.literal(prefix + '_migrator') + ';', self.admin), '0')
        try:
            self.sql('CREATE TABLE public.permission_probe(id int);', env)
            attempt()
            self.sql('DROP TABLE public.permission_probe;', env)
            self.sql('CREATE ROLE ' + name + ';', self.admin)
            attempt()
        finally:
            self.sql('DROP DATABASE ' + database + ' WITH (FORCE);', self.admin)
            for kind in roles.KINDS:
                self.sql('DROP ROLE IF EXISTS ' + prefix + '_' + kind + ';', self.admin)

    def test_other_database_ownership_is_rejected(self):
        database = 'pwim_perm_test_' + uuid.uuid4().hex[:16]
        self.sql('CREATE DATABASE ' + database + ' TEMPLATE template0;', self.admin)
        try:
            self.sql('CREATE SCHEMA permission_probe AUTHORIZATION ' + self.names['migrator'] + ';', dict(self.admin, PGDATABASE=database))
            self.provision('bootstrap', False)
        finally:
            self.sql('DROP DATABASE ' + database + ' WITH (FORCE);', self.admin)

    def test_explicit_catalog_acl_database_acl_and_role_settings_are_rejected(self):
        core = self.names['core']
        # Never select credential contents; only inject and remove the ACL.
        try:
            self.query('GRANT SELECT ON pg_catalog.pg_authid TO ' + core + ';')
            self.provision('grant', False)
            self.query('REVOKE SELECT ON pg_catalog.pg_authid FROM ' + core + ';')
            self.query('ALTER ROLE ' + core + ' IN DATABASE ' + self.database + " SET search_path='public';")
            self.provision('grant', False)
            self.query('ALTER ROLE ' + core + ' IN DATABASE ' + self.database + ' RESET ALL;')
            self.sql('GRANT CONNECT ON DATABASE postgres TO ' + core + ';', self.admin)
            self.provision('grant', False)
        finally:
            self.query('REVOKE SELECT ON pg_catalog.pg_authid FROM ' + core + ';')
            self.query('ALTER ROLE ' + core + ' IN DATABASE ' + self.database + ' RESET ALL;')
            self.sql('REVOKE CONNECT ON DATABASE postgres FROM ' + core + ';', self.admin)
        self.provision('grant')


if __name__ == '__main__':
    unittest.main()

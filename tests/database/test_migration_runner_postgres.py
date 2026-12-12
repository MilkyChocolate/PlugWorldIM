"""Mandatory PostgreSQL 16 acceptance tests, each in a unique disposable DB."""
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
import uuid

from test_migration_runner import runner, write_bundle


class PostgresMigrationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if os.environ.get('PWIM_TEST_POSTGRES') != '1':
            raise RuntimeError('BLOCKED: set PWIM_TEST_POSTGRES=1 for disposable-database tests')
        cls.admin_env = dict(os.environ)
        cls.admin_env.setdefault('PGDATABASE', 'postgres')
        if cls.sql('SHOW server_version_num;', cls.admin_env).strip()[:2] != '16':
            raise RuntimeError('BLOCKED: PostgreSQL 16 is required')

    @staticmethod
    def sql(statement, env):
        command = runner.psql_command()
        command[1:1] = ['-A', '-t']
        process_env = dict(env, PGCLIENTENCODING='UTF8')
        process = subprocess.run(command, input=statement, text=True, encoding='utf-8', errors='replace',
                                 stdout=subprocess.PIPE, stderr=subprocess.PIPE, env=process_env, timeout=150)
        if process.returncode:
            raise AssertionError('test database SQL failed (details suppressed)')
        return process.stdout

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.path = Path(self.temp.name)
        self.database = 'pwim_migration_test_' + uuid.uuid4().hex
        self.sql(f'CREATE DATABASE {self.database} TEMPLATE template0;', self.admin_env)
        self.addCleanup(self.sql, f'DROP DATABASE {self.database} WITH (FORCE);', self.admin_env)
        self.env = dict(self.admin_env, PGDATABASE=self.database)

    def migrate(self, target=None, authorization=None):
        runner.execute(runner.build_script(runner.load_bundle(self.path), target, authorization), env=self.env)

    def query(self, statement):
        return self.sql(statement, self.env).strip()

    def test_empty_database_first_apply_and_repeat(self):
        write_bundle(self.path)
        self.migrate()
        stamp = self.query('SELECT applied_at FROM pwim_migration.history;')
        self.migrate()
        self.assertEqual(self.query('SELECT count(*) FROM pwim_migration.history;'), '1')
        self.assertEqual(self.query('SELECT applied_at FROM pwim_migration.history;'), stamp)

    def test_upgrade_preserves_existing_data_and_constraints(self):
        write_bundle(self.path)
        self.migrate()
        self.query('INSERT INTO public.migration_probe VALUES (7);')
        write_bundle(self.path, 2)
        self.migrate()
        self.assertEqual(self.query('SELECT id, note IS NULL FROM public.migration_probe;'), '7|t')
        with self.assertRaises(AssertionError):
            self.query('INSERT INTO public.migration_probe(id) VALUES (7);')

    def test_concurrent_runs_serialize_and_apply_once(self):
        write_bundle(self.path, first_sql='CREATE TABLE public.migration_probe (id integer); SELECT pg_sleep(0.7); INSERT INTO public.migration_probe VALUES(1);')
        with ThreadPoolExecutor(max_workers=2) as pool:
            futures = [pool.submit(self.migrate) for _ in range(2)]
            for future in futures:
                future.result()
        self.assertEqual(self.query('SELECT count(*) FROM public.migration_probe;'), '1')
        self.assertEqual(self.query('SELECT count(*) FROM pwim_migration.history;'), '1')

    def test_failure_rolls_back_ddl_data_and_history(self):
        write_bundle(self.path, first_sql='CREATE TABLE public.migration_probe(id integer); INSERT INTO public.migration_probe VALUES(1); SELECT 1/0;')
        with self.assertRaises(runner.MigrationError):
            self.migrate()
        self.assertEqual(self.query("SELECT to_regclass('public.migration_probe') IS NULL, to_regclass('pwim_migration.history') IS NULL;"), 't|t')

    def test_failed_upgrade_keeps_previous_version_and_data(self):
        write_bundle(self.path)
        self.migrate()
        self.query('INSERT INTO public.migration_probe VALUES(7);')
        write_bundle(self.path, 2)
        (self.path / '0002_test_2.up.sql').write_text('ALTER TABLE public.migration_probe ADD COLUMN note text; DELETE FROM public.migration_probe; SELECT 1/0;')
        with self.assertRaises(runner.MigrationError):
            self.migrate()
        self.assertEqual(self.query('SELECT id FROM public.migration_probe;'), '7')
        self.assertEqual(self.query('SELECT max(version) FROM pwim_migration.history;'), '1')
        self.assertEqual(self.query("SELECT count(*) FROM information_schema.columns WHERE table_name='migration_probe' AND column_name='note';"), '0')

    def test_checksum_change_refused(self):
        write_bundle(self.path)
        self.migrate()
        (self.path / '0001_test_1.up.sql').write_text('CREATE TABLE public.changed(id integer);')
        with self.assertRaisesRegex(runner.MigrationError, 'PWIM_HISTORY_MISMATCH'):
            self.migrate()
        self.assertEqual(self.query("SELECT to_regclass('public.changed') IS NULL;"), 't')

    def test_unknown_applied_version_refused(self):
        write_bundle(self.path)
        self.migrate()
        self.query("INSERT INTO pwim_migration.history(version,name,checksum) VALUES(2,'unknown',repeat('0',64));")
        with self.assertRaisesRegex(runner.MigrationError, 'PWIM_HISTORY_MISMATCH'):
            self.migrate()

    def test_history_gap_refused(self):
        write_bundle(self.path, 2)
        self.migrate()
        self.query('DELETE FROM pwim_migration.history WHERE version=1;')
        with self.assertRaisesRegex(runner.MigrationError, 'PWIM_HISTORY_GAP'):
            self.migrate()

    def test_unmanaged_public_and_other_schema_refused(self):
        write_bundle(self.path)
        self.query('CREATE TABLE public.existing(id integer);')
        with self.assertRaisesRegex(runner.MigrationError, 'PWIM_UNMANAGED_DATABASE'):
            self.migrate()
        self.query('DROP TABLE public.existing; CREATE SCHEMA other; CREATE TABLE other.existing(id integer);')
        with self.assertRaisesRegex(runner.MigrationError, 'PWIM_UNMANAGED_DATABASE'):
            self.migrate()
        self.assertEqual(self.query("SELECT to_regclass('pwim_migration.history') IS NULL;"), 't')

    def test_user_schema_with_pg_prefix_not_mistaken_for_system(self):
        write_bundle(self.path)
        self.query('CREATE SCHEMA pgfoo;')
        with self.assertRaisesRegex(runner.MigrationError, 'PWIM_UNMANAGED_DATABASE'):
            self.migrate()

    def test_unqualified_table_targets_public(self):
        write_bundle(self.path, first_sql='CREATE TABLE migration_probe(id integer);')
        self.migrate()
        self.assertEqual(self.query("SELECT to_regclass('public.migration_probe') IS NOT NULL, to_regclass('pg_catalog.migration_probe') IS NULL;"), 't|t')

    def test_sql_text_containing_outer_dollar_delimiters_roundtrips(self):
        write_bundle(self.path, first_sql="CREATE TABLE public.migration_probe(note text); INSERT INTO public.migration_probe VALUES ('user''s $pwim$ and $pwim_1$');")
        script = runner.build_script(runner.load_bundle(self.path))
        self.assertIn('DO $pwim_2$', script)
        self.migrate()
        self.assertEqual(self.query('SELECT note FROM public.migration_probe;'), "user's $pwim$ and $pwim_1$")

    def test_rollback_requires_explicit_current_version(self):
        write_bundle(self.path, 2, rollback=True)
        self.migrate()
        with self.assertRaisesRegex(runner.MigrationError, 'PWIM_ROLLBACK_NOT_AUTHORIZED'):
            self.migrate(1)
        with self.assertRaisesRegex(runner.MigrationError, 'PWIM_ROLLBACK_NOT_AUTHORIZED'):
            self.migrate(0, 1)
        self.assertEqual(self.query('SELECT max(version) FROM pwim_migration.history;'), '2')

    def test_safe_rollback_and_reupgrade(self):
        write_bundle(self.path, 2, rollback=True)
        self.migrate()
        self.query('INSERT INTO public.migration_probe(id) VALUES(7);')
        self.migrate(1, 2)
        self.assertEqual(self.query('SELECT id FROM public.migration_probe;'), '7')
        self.assertEqual(self.query('SELECT max(version) FROM pwim_migration.history;'), '1')
        self.migrate()
        self.assertEqual(self.query('SELECT id,note IS NULL FROM public.migration_probe;'), '7|t')
        self.assertEqual(self.query('SELECT max(version) FROM pwim_migration.history;'), '2')

    def test_dangerous_rollback_refused_and_data_kept(self):
        write_bundle(self.path, 2, rollback=True)
        self.migrate()
        self.query("INSERT INTO public.migration_probe VALUES(7,'keep');")
        with self.assertRaisesRegex(runner.MigrationError, 'PWIM_ROLLBACK_PRECONDITION'):
            self.migrate(1, 2)
        self.assertEqual(self.query('SELECT note FROM public.migration_probe;'), 'keep')
        self.assertEqual(self.query('SELECT max(version) FROM pwim_migration.history;'), '2')

    def test_missing_rollback_metadata_refused(self):
        write_bundle(self.path)
        self.migrate()
        with self.assertRaisesRegex(runner.MigrationError, 'PWIM_ROLLBACK_UNSAFE'):
            self.migrate(0, 1)
        self.assertEqual(self.query('SELECT count(*) FROM pwim_migration.history;'), '1')

    def test_rollback_precondition_must_be_boolean_scalar(self):
        for condition in ['SELECT 1', "SELECT 'true'::text", 'SELECT true, true', 'SELECT true UNION ALL SELECT true', 'SELECT true WHERE false']:
            with self.subTest(condition=condition):
                entries = write_bundle(self.path, rollback=True)
                entries[0]['rollback']['precondition'] = condition
                (self.path / 'manifest.json').write_text(json.dumps({'format': 1, 'migrations': entries}))
                self.migrate()
                with self.assertRaises(runner.MigrationError):
                    self.migrate(0, 1)
                self.assertEqual(self.query('SELECT count(*) FROM pwim_migration.history;'), '1')
                # This is the unique test database, reset for the next condition.
                self.query('DROP TABLE public.migration_probe; DROP SCHEMA pwim_migration CASCADE;')

    def test_stale_authorization_refused_without_down_work(self):
        write_bundle(self.path, 2, rollback=True)
        self.migrate(target=1)
        with self.assertRaisesRegex(runner.MigrationError, 'PWIM_ROLLBACK_NOT_AUTHORIZED'):
            self.migrate(target=1, authorization=2)
        self.assertEqual(self.query('SELECT max(version) FROM pwim_migration.history;'), '1')


if __name__ == '__main__':
    unittest.main()

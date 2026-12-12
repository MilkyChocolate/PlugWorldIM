"""Offline validation of migration inputs. Does not replace PostgreSQL tests."""
import importlib.util
import contextlib
import io
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest import mock

MODULE_PATH = Path(__file__).resolve().parents[2] / 'contracts/database/migrate.py'
spec = importlib.util.spec_from_file_location('pwim_migrate', MODULE_PATH)
runner = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = runner
spec.loader.exec_module(runner)


def write_bundle(path, count=1, rollback=False, first_sql=None):
    entries = []
    for version in range(1, count + 1):
        entry = {'version': version, 'name': f'test_{version}'}
        up = (first_sql or 'CREATE TABLE public.migration_probe (id integer PRIMARY KEY);') if version == 1 else 'ALTER TABLE public.migration_probe ADD COLUMN note text;'
        (path / f'{version:04d}_test_{version}.up.sql').write_text(up, encoding='utf-8')
        if rollback:
            pre = 'SELECT NOT EXISTS (SELECT 1 FROM public.migration_probe)' if version == 1 else 'SELECT NOT EXISTS (SELECT 1 FROM public.migration_probe WHERE note IS NOT NULL)'
            entry['rollback'] = {'safe': True, 'precondition': pre}
            down = 'DROP TABLE public.migration_probe;' if version == 1 else 'ALTER TABLE public.migration_probe DROP COLUMN note;'
            (path / f'{version:04d}_test_{version}.down.sql').write_text(down, encoding='utf-8')
        entries.append(entry)
    (path / 'manifest.json').write_text(json.dumps({'format': 1, 'migrations': entries}), encoding='utf-8')
    return entries


class BundleValidationTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.path = Path(self.temp.name)

    def manifest(self, value):
        (self.path / 'manifest.json').write_text(json.dumps(value), encoding='utf-8')

    def test_valid_contiguous_bundle_and_identity_hash(self):
        write_bundle(self.path, 2, True)
        first = runner.load_bundle(self.path)
        self.assertEqual([m.version for m in first], [1, 2])
        self.assertEqual(first, runner.load_bundle(self.path))
        source = self.path / '0001_test_1.up.sql'
        source.write_text(source.read_text() + '\n-- reviewed edit', encoding='utf-8')
        self.assertNotEqual(first[0].checksum, runner.load_bundle(self.path)[0].checksum)

    def test_hash_covers_rollback_precondition_and_down_sql(self):
        entries = write_bundle(self.path, rollback=True)
        old = runner.load_bundle(self.path)[0].checksum
        entries[0]['rollback']['precondition'] = 'SELECT false'
        self.manifest({'format': 1, 'migrations': entries})
        second = runner.load_bundle(self.path)[0].checksum
        self.assertNotEqual(old, second)
        (self.path / '0001_test_1.down.sql').write_text('DROP TABLE public.migration_probe; -- edit')
        self.assertNotEqual(second, runner.load_bundle(self.path)[0].checksum)

    def test_empty_manifest_refused(self):
        self.manifest({'format': 1, 'migrations': []})
        with self.assertRaises(runner.MigrationError):
            runner.load_bundle(self.path)

    def test_gaps_duplicates_and_invalid_versions_refused(self):
        for invalid in [0, 2, True, '1']:
            with self.subTest(version=invalid):
                self.manifest({'format': 1, 'migrations': [{'version': invalid, 'name': 'test'}]})
                with self.assertRaises(runner.MigrationError):
                    runner.load_bundle(self.path)

    def test_path_traversal_and_extra_files_refused(self):
        self.manifest({'format': 1, 'migrations': [{'version': 1, 'name': '../escape'}]})
        with self.assertRaises(runner.MigrationError):
            runner.load_bundle(self.path)
        write_bundle(self.path)
        (self.path / 'unexpected.sql').write_text('SELECT 1;')
        with self.assertRaises(runner.MigrationError):
            runner.load_bundle(self.path)

    def test_missing_sql_refused(self):
        write_bundle(self.path)
        (self.path / '0001_test_1.up.sql').unlink()
        with self.assertRaises(OSError):
            runner.load_bundle(self.path)

    def test_manifest_unknown_fields_or_boolean_format_refused(self):
        entries = write_bundle(self.path)
        for manifest in [{'format': True, 'migrations': entries}, {'format': 1, 'migrations': entries, 'extra': 1}]:
            self.manifest(manifest)
            with self.assertRaises(runner.MigrationError):
                runner.load_bundle(self.path)

    def test_rollback_requires_safe_metadata(self):
        entries = write_bundle(self.path, rollback=True)
        entries[0]['rollback']['safe'] = False
        self.manifest({'format': 1, 'migrations': entries})
        with self.assertRaises(runner.MigrationError):
            runner.load_bundle(self.path)

    def test_transaction_and_psql_escape_rejected(self):
        for sql in ['COMMIT;', 'SELECT 1; ROLLBACK;', '\\! echo bad', 'COPY x FROM STDIN;',
                    'DO $$ BEGIN END $$;', 'SET search_path=evil;', 'CALL something();',
                    'CREATE FUNCTION evil() RETURNS int LANGUAGE sql AS \'SELECT 1\';',
                    "SELECT E'hello';", 'INSERT INTO pwim_migration.history VALUES(1);']:
            with self.subTest(sql=sql), self.assertRaises(runner.MigrationError):
                runner.statements(sql)

    def test_quotes_comments_and_semicolons(self):
        sql = "-- COMMIT\n INSERT INTO public.x VALUES ('can''t; COMMIT'); /* nested /* comment */ */ SELECT 1;"
        self.assertEqual(len(runner.statements(sql)), 2)
        for sql in ["SELECT 'unclosed", 'SELECT 1; /* unclosed', '  -- only comment']:
            with self.subTest(sql=sql), self.assertRaises(runner.MigrationError):
                runner.statements(sql)

    def test_precondition_must_be_single_select(self):
        for sql in ['DELETE FROM public.x;', 'SELECT true; SELECT false;']:
            with self.subTest(sql=sql), self.assertRaises(runner.MigrationError):
                runner.statements(sql, precondition=True)

    def test_target_and_rollback_authorization_bounds(self):
        write_bundle(self.path)
        migrations = runner.load_bundle(self.path)
        for target, authorization in [(-1, None), (2, None), (1, 1), (0, 2)]:
            with self.subTest(target=target), self.assertRaises(runner.MigrationError):
                runner.build_script(migrations, target, authorization)
        script = runner.build_script(migrations)
        self.assertIn('pg_advisory_xact_lock', script)
        self.assertTrue(script.startswith('BEGIN;'))
        self.assertTrue(script.endswith('COMMIT;\n'))

    def test_connection_errors_do_not_echo_secret_or_promise_rollback(self):
        failure = runner.subprocess.CompletedProcess([], 2, 'private database output', 'password=secret host=private')
        with mock.patch.object(runner, 'psql_command', return_value=['psql']), mock.patch.object(runner.subprocess, 'run', return_value=failure) as call:
            with self.assertRaises(runner.MigrationError) as error:
                runner.execute('BEGIN; COMMIT;', env={'PGDATABASE': 'fixture'})
        self.assertNotIn('secret', str(error.exception))
        self.assertNotIn('rolled back', str(error.exception))
        self.assertEqual(call.call_args.kwargs['env']['PGCLIENTENCODING'], 'UTF8')
        self.assertEqual(call.call_args.kwargs['errors'], 'replace')

    def test_implicit_database_refused(self):
        with self.assertRaisesRegex(runner.MigrationError, 'select a database explicitly'):
            runner.execute('BEGIN; COMMIT;', env={})

    def test_cli_invalid_bundle_has_nonzero_safe_diagnostic(self):
        stderr = io.StringIO()
        secret_path = self.path / 'private-material-name'
        with contextlib.redirect_stderr(stderr):
            code = runner.main(['--directory', str(secret_path)])
        self.assertEqual(code, 1)
        self.assertNotIn(str(secret_path), stderr.getvalue())
        self.assertIn('cannot read a valid migration bundle', stderr.getvalue())

    def test_sql_newlines_are_normalized_for_hashing(self):
        write_bundle(self.path)
        sql_path = self.path / '0001_test_1.up.sql'
        sql_path.write_bytes(b'CREATE TABLE public.migration_probe (id integer);\n')
        checksum = runner.load_bundle(self.path)[0].checksum
        sql_path.write_bytes(b'CREATE TABLE public.migration_probe (id integer);\r\n')
        self.assertEqual(checksum, runner.load_bundle(self.path)[0].checksum)


if __name__ == '__main__':
    unittest.main()

"""Isolated real Compose infrastructure tests; no Java application success claims."""
import importlib.util
import json
import os
from pathlib import Path
import socket
import ssl
import subprocess
import sys
import tempfile
import time
import unittest
import urllib.request
import uuid

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location('prepare', ROOT / 'deploy/prepare-local.py')
prepare = importlib.util.module_from_spec(spec)
spec.loader.exec_module(prepare)


class LocalConfigTests(unittest.TestCase):
    def test_prepare_credentials_and_roles(self):
        target = Path(tempfile.gettempdir()) / ('pwim_prepare_' + uuid.uuid4().hex)
        prepare.prepare(target)
        for role in ('core', 'gateway'):
            config = json.loads((target / role / 'config.json').read_text())
            self.assertEqual('pwim_local_' + role, config['postgresUser'])
            self.assertGreaterEqual(len((target / role / config['postgresPasswordFile']).read_text()), 32)
            self.assertFalse((target / role / 'secrets/admin-password').exists())
        self.assertNotEqual((target / 'secrets/core-password').read_text(), (target / 'secrets/gateway-password').read_text())
        before = (target / 'secrets/admin-password').read_text()
        with self.assertRaises(FileExistsError):
            prepare.prepare(target)
        self.assertEqual(before, (target / 'secrets/admin-password').read_text())

    def test_reject_unsafe_target_and_port(self):
        with self.assertRaises(ValueError):
            prepare.prepare(ROOT / 'unsafe-config')
        with self.assertRaises(ValueError):
            prepare.prepare(Path(tempfile.gettempdir()) / ('pwim_prepare_' + uuid.uuid4().hex), 0)


class ComposeTests(unittest.TestCase):
    @classmethod
    def command(cls, args, check=True, input=None, timeout=360):
        # Preserve LF over Docker stdin on Windows (text mode would add CR to passwords).
        result = subprocess.run(cls.docker + args, input=input.encode('utf-8') if input is not None else None,
                                stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=timeout)
        result.stdout = result.stdout.decode('utf-8', errors='replace')
        result.stderr = result.stderr.decode('utf-8', errors='replace')
        if check and result.returncode:
            raise AssertionError('Docker operation failed: ' + ' '.join(args[:3]) + '\n' + result.stderr[-2500:])
        return result

    @classmethod
    def compose(cls, args, **kwargs):
        return cls.command(['compose', '--project-name', cls.project, '--env-file', str(cls.local / 'compose.env'),
                            '--file', str(ROOT / 'deploy/compose.yaml')] + args, **kwargs)

    @classmethod
    def setUpClass(cls):
        cls.project = 'pwimtest' + uuid.uuid4().hex[:16]
        cls.local = Path(tempfile.gettempdir()) / cls.project
        sock = socket.socket()
        sock.bind(('127.0.0.1', 0))
        cls.port = sock.getsockname()[1]
        sock.close()
        prepare.prepare(cls.local, cls.port)
        cls.docker = ['docker']
        if os.name == 'nt':
            cls.docker += ['--config', str(cls.local / 'docker-config'), '--host', 'npipe:////./pipe/dockerDesktopLinuxEngine']
            (cls.local / 'docker-config').mkdir()
        cls.command(['info', '--format', '{{.ServerVersion}}'])
        cls.addClassCleanup(cls.cleanup)
        cls.compose(['build', 'migrate'], timeout=600)
        cls.compose(['up', '-d', '--wait', 'postgres', 'nats', 'caddy'], timeout=240)
        cls.compose(['up', '--no-deps', '--abort-on-container-exit', '--exit-code-from', 'migrate', 'migrate'])

    @classmethod
    def cleanup(cls):
        # Refuse destructive cleanup if any selected resource has an unexpected label.
        ids = cls.command(['ps', '-aq', '--filter', 'label=com.docker.compose.project=' + cls.project]).stdout.split()
        for cid in ids:
            label = cls.command(['inspect', '--format', '{{index .Config.Labels "com.docker.compose.project"}}', cid]).stdout.strip()
            if label != cls.project:
                raise AssertionError('Test cleanup label mismatch')
        volumes = cls.command(['volume', 'ls', '-q', '--filter', 'label=com.docker.compose.project=' + cls.project]).stdout.split()
        for name in volumes:
            label = cls.command(['volume', 'inspect', '--format', '{{index .Labels "com.docker.compose.project"}}', name]).stdout.strip()
            if label != cls.project:
                raise AssertionError('Test volume cleanup label mismatch')
        cls.compose(['down', '--volumes', '--remove-orphans'], timeout=180)
        if cls.command(['ps', '-aq', '--filter', 'label=com.docker.compose.project=' + cls.project]).stdout.strip():
            raise AssertionError('Test containers remain')

    @classmethod
    def sql(cls, sql, role='pwim_admin', password=None, check=True):
        # Password goes only through stdin to a shell reading a secret file, never argv/env rendering.
        kind = 'admin' if role == 'pwim_admin' else role.removeprefix('pwim_local_')
        secret = password or (cls.local / 'secrets' / (kind + '-password')).read_text()
        return cls.compose(['exec', '-T', 'postgres', 'sh', '-c',
                            'IFS= read -r PGPASSWORD; export PGPASSWORD; exec psql -X -w -v ON_ERROR_STOP=1 -At -h 127.0.0.1 -U "$1" -d plugworldim',
                            'sh', role], input=secret + '\n' + sql, check=check)

    def test_01_compose_structure_and_missing_config(self):
        rendered = json.loads(self.compose(['config', '--format', 'json']).stdout)
        self.assertEqual(set(rendered['services']), {'postgres', 'nats', 'migrate', 'core', 'gateway', 'caddy'})
        for name in ('postgres', 'nats', 'migrate', 'core', 'gateway'):
            self.assertFalse(rendered['services'][name].get('ports'))
        for name in ('core', 'gateway'):
            self.assertEqual('service_completed_successfully', rendered['services'][name]['depends_on']['migrate']['condition'])
        for path in (self.local / 'secrets').iterdir():
            self.assertNotIn(path.read_text(), json.dumps(rendered))
        env = dict(os.environ)
        env.pop('PWIM_LOCAL_DIR', None)
        result = subprocess.run(self.docker + ['compose', '-f', str(ROOT / 'deploy/compose.yaml'), 'config'], env=env,
                                stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        self.assertNotEqual(0, result.returncode)

    def test_02_real_schema_and_password_authorization(self):
        self.assertEqual('2', self.sql('SELECT count(*) FROM pwim_migration.history;').stdout.strip())
        self.assertEqual('9', self.sql("SELECT count(*) FROM pg_tables WHERE schemaname='public';").stdout.strip())
        self.assertEqual('0', self.sql('SELECT count(*) FROM users;', 'pwim_local_core').stdout.strip())
        self.sql('SELECT user_id, client_type, session_id, session_epoch, status, expires_at FROM sessions;', 'pwim_local_gateway')
        self.assertNotEqual(0, self.sql('SELECT password_hash FROM users;', 'pwim_local_gateway', check=False).returncode)
        self.assertNotEqual(0, self.sql('CREATE TABLE forbidden(id integer);', 'pwim_local_core', check=False).returncode)
        self.assertNotEqual(0, self.sql('SELECT 1;', 'pwim_local_core', password='deliberately-wrong-password', check=False).returncode)

    def test_03_tls_validation_and_trusted_health(self):
        self.compose(['exec', '-T', 'caddy', 'caddy', 'validate', '--config', '/etc/caddy/Caddyfile', '--adapter', 'caddyfile'])
        certificate = self.compose(['exec', '-T', 'caddy', 'cat', '/data/caddy/pki/authorities/local/root.crt']).stdout
        context = ssl.create_default_context(cadata=certificate)
        with urllib.request.urlopen('https://localhost:' + str(self.port) + '/__infra/tls-health', context=context, timeout=15) as result:
            self.assertEqual(200, result.status)
            self.assertEqual(b'caddy-tls-ok', result.read())

    def test_04_reentry_and_persistent_restart(self):
        before = self.sql('SELECT version::text || checksum FROM pwim_migration.history ORDER BY version;').stdout
        self.compose(['up', '--no-deps', '--abort-on-container-exit', '--exit-code-from', 'migrate', 'migrate'])
        self.compose(['restart', 'postgres', 'caddy'])
        for attempt in range(60):
            result = self.sql('SELECT version::text || checksum FROM pwim_migration.history ORDER BY version;', check=False)
            if result.returncode == 0:
                break
            time.sleep(1)
        self.assertEqual(0, result.returncode)
        self.assertEqual(before, result.stdout)

    def test_05_migration_failure_blocks_java_start(self):
        # Fault injection is a Compose override only; the verified migration bundle stays unchanged.
        override = self.local / 'failure.json'
        override.write_text(json.dumps({'services': {
            'migrate': {'entrypoint': ['python3', '-c', 'raise SystemExit(23)']},
            'core': {'image': 'postgres:16-alpine', 'build': None},
            'gateway': {'image': 'postgres:16-alpine', 'build': None}}}), encoding='utf-8')
        result = self.compose(['-f', str(override), 'up', '-d', '--no-build', 'core', 'gateway'], check=False)
        self.assertNotEqual(0, result.returncode)
        migration_ids = self.compose(['ps', '--all', '-q', 'migrate']).stdout.split()
        self.assertEqual(1, len(migration_ids), 'faulted migrator must exist')
        self.assertEqual('23', self.command(['inspect', '--format', '{{.State.ExitCode}}', migration_ids[0]]).stdout.strip())
        self.assertEqual('["python3","-c","raise SystemExit(23)"]',
                         self.command(['inspect', '--format', '{{json .Config.Entrypoint}}', migration_ids[0]]).stdout.strip())
        for role in ('core', 'gateway'):
            ids = self.compose(['ps', '--all', '-q', role]).stdout.split()
            for cid in ids:
                started = self.command(['inspect', '--format', '{{.State.StartedAt}}', cid]).stdout.strip()
                self.assertTrue(started.startswith('0001-01-01'), role + ' unexpectedly started')


if __name__ == '__main__':
    suite = unittest.TestSuite()
    suite.addTests(unittest.defaultTestLoader.loadTestsFromTestCase(LocalConfigTests))
    if not os.environ.get('PWIM_DEPLOY_OFFLINE'):
        suite.addTests(unittest.defaultTestLoader.loadTestsFromTestCase(ComposeTests))
    outcome = unittest.TextTestRunner(verbosity=2).run(suite)
    sys.exit(0 if outcome.wasSuccessful() and outcome.testsRun > 0 and not outcome.skipped else 1)

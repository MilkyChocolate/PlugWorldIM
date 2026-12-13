"""One-shot identity bootstrap, migration as owner, then application grants."""
import os
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]


def run():
    env = {k: v for k, v in os.environ.items()
           if not k.startswith('PG') and not k.startswith('PWIM_')}
    env.update(PGHOST=os.environ['PGHOST'], PGPORT=os.environ['PGPORT'],
               PGDATABASE=os.environ['PGDATABASE'], PGCLIENTENCODING='UTF8')
    if env['PGDATABASE'] != 'plugworldim':
        raise ValueError('dedicated database required')
    passwords = {kind: Path('/run/secrets/' + kind + '-password')
                 .read_text(encoding='utf-8').strip()
                 for kind in ('admin', 'migrator', 'core', 'gateway')}
    if any(len(value) < 16 for value in passwords.values()):
        raise ValueError('invalid credentials')
    script = str(ROOT / 'contracts/database/provision_roles.py')
    admin = dict(env, PGUSER='pwim_admin', PGPASSWORD=passwords['admin'])
    for kind in ('migrator', 'core', 'gateway'):
        admin['PWIM_' + kind.upper() + '_PASSWORD_FILE'] = '/run/secrets/' + kind + '-password'
    commands = [
        ([sys.executable, script, 'bootstrap', '--confirm-database', env['PGDATABASE']], admin),
        ([sys.executable, str(ROOT / 'contracts/database/migrate.py'), '--directory',
          str(ROOT / 'contracts/database/migrations')],
         dict(env, PGUSER='pwim_local_migrator', PGPASSWORD=passwords['migrator'])),
        ([sys.executable, script, 'grant', '--confirm-database', env['PGDATABASE']], admin),
    ]
    for index, (command, child_env) in enumerate(commands, 1):
        result = subprocess.run(command, env=child_env, capture_output=True, timeout=180)
        if result.returncode:
            print('Deployment migration stage ' + str(index) + ' failed; database state requires inspection.', file=sys.stderr)
            return 1
        print('Deployment migration stage ' + str(index) + ' completed.')
    return 0


if __name__ == '__main__':
    try:
        sys.exit(run())
    except (OSError, ValueError, KeyError, subprocess.SubprocessError):
        print('Deployment migration failed; check dedicated database and secret files.', file=sys.stderr)
        sys.exit(1)

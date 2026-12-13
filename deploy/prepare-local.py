"""Create new local configuration and random credentials; never overwrite."""
import argparse
import json
from pathlib import Path
import secrets
import tempfile


def prepare(destination, port=8443):
    target = Path(destination).resolve()
    repo = Path(__file__).resolve().parents[1]
    temp = Path(tempfile.gettempdir()).resolve()
    if target == temp or not (temp in target.parents or (repo / 'secrets') in target.parents):
        raise ValueError('choose a new directory below TEMP or repository secrets/')
    if not 1024 <= port <= 65535:
        raise ValueError('port must be 1024..65535')
    target.mkdir(mode=0o700, parents=True, exist_ok=False)
    (target / 'secrets').mkdir(mode=0o700)
    values = {kind: secrets.token_urlsafe(36) for kind in ('admin', 'migrator', 'core', 'gateway')}
    signing = secrets.token_urlsafe(48)
    for kind, value in values.items():
        (target / 'secrets' / (kind + '-password')).write_text(value, encoding='utf-8')
    for role in ('core', 'gateway'):
        folder = target / role
        # Parent stays private; the separately mounted subtree is readable by UID 10001.
        folder.mkdir(mode=0o755)
        (folder / 'secrets').mkdir(mode=0o755)
        config = json.loads((repo / 'deploy/config' / (role + '.example.json')).read_text(encoding='utf-8'))
        config['publicOrigin'] = 'https://localhost:' + str(port)
        (folder / 'config.json').write_text(json.dumps(config, indent=2) + '\n', encoding='utf-8')
        (folder / 'secrets/postgres-password').write_text(values[role], encoding='utf-8')
        (folder / 'secrets/jwt-signing-key').write_text(signing, encoding='utf-8')
        for filename in (folder / 'config.json', folder / 'secrets/postgres-password', folder / 'secrets/jwt-signing-key'):
            filename.chmod(0o644)
    (target / 'compose.env').write_text('PWIM_LOCAL_DIR=' + target.as_posix() + '\nPWIM_HTTPS_PORT=' + str(port) + '\n', encoding='utf-8')
    return target


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--directory', required=True)
    parser.add_argument('--https-port', type=int, default=8443)
    args = parser.parse_args()
    try:
        prepare(args.directory, args.https_port)
        print('Local configuration created. Use its compose.env with docker compose --env-file.')
    except (OSError, ValueError):
        parser.exit(1, 'Local configuration rejected; select a new protected local directory and valid port.\n')

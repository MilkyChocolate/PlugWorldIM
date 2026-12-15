"""Restore the selected official Swagger UI files, verifying the pinned npm archive."""
import argparse
import base64
import hashlib
import io
import json
from pathlib import Path
import tarfile
import urllib.request

ROOT = Path(__file__).resolve().parent


def prepare(archive=None):
    lock = json.loads((ROOT / 'vendor-lock.json').read_text(encoding='utf-8'))
    raw = Path(archive).read_bytes() if archive else urllib.request.urlopen(lock['url'], timeout=60).read()
    actual = 'sha512-' + base64.b64encode(hashlib.sha512(raw).digest()).decode()
    if actual != lock['integrity']:
        raise ValueError('Swagger UI archive integrity mismatch')
    destination = ROOT / 'public/vendor'
    destination.mkdir(parents=True, exist_ok=True)
    with tarfile.open(fileobj=io.BytesIO(raw), mode='r:gz') as package:
        for name in lock['files']:
            if '/' in name or '\\' in name:
                raise ValueError('Only explicit archive filenames are allowed')
            member = package.getmember('package/' + name)
            if not member.isfile():
                raise ValueError('Swagger UI resource is not a regular file')
            data = package.extractfile(member).read()
            (destination / name).write_bytes(data)
    print('Restored swagger-ui-dist ' + lock['version'] + '; archive integrity verified')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--archive', help='Optional already downloaded npm tarball')
    prepare(parser.parse_args().archive)

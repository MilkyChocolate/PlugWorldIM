"""Fail-closed PostgreSQL 16 migration runner; Python 3.10+, no third-party packages."""
from __future__ import annotations

import argparse
from dataclasses import dataclass
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys


class MigrationError(ValueError):
    pass


@dataclass(frozen=True)
class Migration:
    version: int
    name: str
    up: tuple[str, ...]
    down: tuple[str, ...]
    precondition: str | None
    checksum: str


def statements(sql: str, *, precondition: bool = False) -> tuple[str, ...]:
    """Small, deliberately restricted SQL interface, not a general SQL parser.

    Comments, ordinary quoted strings/identifiers and statement separators are
    recognized. Dollar quotes, escape strings and psql commands are unsupported.
    Only reviewed DDL/DML is accepted; no session or transaction control.
    """
    chunks, clean, raw = [], [], []
    i = 0
    while i < len(sql):
        c = sql[i]
        if sql.startswith('--', i):
            end = sql.find('\n', i)
            i = len(sql) if end < 0 else end
            clean.append(' ')
            raw.append(' ')
            continue
        if sql.startswith('/*', i):
            depth = 1
            i += 2
            while i < len(sql) and depth:
                if sql.startswith('/*', i):
                    depth += 1
                    i += 2
                elif sql.startswith('*/', i):
                    depth -= 1
                    i += 2
                else:
                    i += 1
            if depth:
                raise MigrationError('unterminated SQL comment')
            clean.append(' ')
            raw.append(' ')
            continue
        if c in "'\"":
            quote, start = c, i
            if quote == "'" and i and sql[i - 1] in 'eE' and (i < 2 or not (sql[i - 2].isalnum() or sql[i - 2] == '_')):
                raise MigrationError('escape-string syntax is unsupported')
            i += 1
            while i < len(sql):
                if sql[i] == '\\':
                    raise MigrationError('SQL backslashes are unsupported')
                if sql[i] == quote:
                    i += 1
                    if i < len(sql) and sql[i] == quote:
                        i += 1
                        continue
                    break
                i += 1
            else:
                raise MigrationError('unterminated SQL quote')
            value = sql[start:i]
            if quote == '"' and 'pwim_migration' in value.lower():
                raise MigrationError('reserved migration namespace')
            raw.append(value)
            clean.append(' identifier ' if quote == '"' else ' literal ')
            continue
        if c in '\\$':
            raise MigrationError('psql commands and dollar quoting are unsupported')
        if c == ';':
            if ''.join(clean).strip():
                chunks.append((''.join(raw).strip(), ''.join(clean).strip()))
            clean, raw = [], []
        else:
            clean.append(c)
            raw.append(c)
        i += 1
    if ''.join(clean).strip():
        chunks.append((''.join(raw).strip(), ''.join(clean).strip()))
    if not chunks:
        raise MigrationError('empty SQL')
    for _, code in chunks:
        if re.search(r'\bpwim_migration\b', code, re.I):
            raise MigrationError('reserved migration namespace')
        # Fixed allowlist excludes COPY, DO, CALL, CREATE FUNCTION, SET, and all
        # transaction commands. Functions invoked by trusted SQL remain reviewed.
        if not re.match(r'^(CREATE\s+(TABLE|(?:UNIQUE\s+)?INDEX)\b|ALTER\s+TABLE\b|'
                        r'DROP\s+(TABLE|INDEX)\b|INSERT\s+INTO\b|UPDATE\b|DELETE\s+FROM\b|SELECT\b)', code, re.I):
            raise MigrationError('unsupported SQL statement')
    if precondition and (len(chunks) != 1 or not re.match(r'^SELECT\b', chunks[0][1], re.I)):
        raise MigrationError('rollback precondition must be one SELECT returning one boolean')
    return tuple(value for value, _ in chunks)


def load_bundle(directory: Path) -> tuple[Migration, ...]:
    directory = directory.resolve(strict=True)
    manifest_path = directory / 'manifest.json'
    if manifest_path.is_symlink():
        raise MigrationError('symlink manifest is forbidden')
    manifest = json.loads(manifest_path.read_text(encoding='utf-8'))
    if not isinstance(manifest, dict) or set(manifest) != {'format', 'migrations'} or type(manifest['format']) is not int or manifest['format'] != 1:
        raise MigrationError('manifest requires format=1 and migrations')
    entries = manifest['migrations']
    if not isinstance(entries, list) or not entries:
        raise MigrationError('no migrations; refusing to initialize a database')
    result, expected_files = [], set()
    for version, entry in enumerate(entries, 1):
        if not isinstance(entry, dict) or set(entry) - {'version', 'name', 'rollback'}:
            raise MigrationError('invalid migration entry')
        if type(entry.get('version')) is not int or entry['version'] != version or version > 9999:
            raise MigrationError('versions must be contiguous integers starting at 1')
        name = entry.get('name')
        if not isinstance(name, str) or not re.fullmatch(r'[a-z][a-z0-9_]{0,62}', name):
            raise MigrationError('invalid migration name')
        rollback = entry.get('rollback')
        if rollback is not None and (not isinstance(rollback, dict) or set(rollback) != {'safe', 'precondition'}
                                    or rollback['safe'] is not True or not isinstance(rollback['precondition'], str)):
            raise MigrationError('rollback requires safe=true and a SQL precondition')
        raw_files = {}
        for direction in ('up', 'down') if rollback is not None else ('up',):
            filename = f'{version:04d}_{name}.{direction}.sql'
            expected_files.add(filename)
            path = directory / filename
            if path.is_symlink() or path.resolve().parent != directory:
                raise MigrationError('migration must be a regular local file')
            raw_files[direction] = path.read_text(encoding='utf-8')
        up = statements(raw_files['up'])
        down = statements(raw_files['down']) if rollback is not None else ()
        pre = statements(rollback['precondition'], precondition=True)[0] if rollback is not None else None
        digest = hashlib.sha256(json.dumps({'format': 1, 'entry': entry, 'sql': raw_files},
                                          sort_keys=True, separators=(',', ':'), ensure_ascii=False).encode()).hexdigest()
        result.append(Migration(version, name, up, down, pre, digest))
    if {p.name for p in directory.glob('*.sql')} != expected_files:
        raise MigrationError('unexpected SQL file or missing declared SQL file')
    return tuple(result)


def literal(value: str) -> str:
    return "'" + value.replace("'", "''") + "'"


def build_script(migrations: tuple[Migration, ...], target: int | None = None,
                 allow_rollback: int | None = None) -> str:
    if not migrations:
        raise MigrationError('no migrations')
    target = len(migrations) if target is None else target
    if not 0 <= target <= len(migrations):
        raise MigrationError('target outside declared migration range')
    if allow_rollback is not None and not target < allow_rollback <= len(migrations):
        raise MigrationError('rollback authorization must name the expected current version above target')
    expected = ','.join(f'({m.version},{literal(m.name)},{literal(m.checksum)})' for m in migrations)
    body = [f"""
IF current_setting('server_version_num')::integer / 10000 <> 16 THEN
  RAISE EXCEPTION 'PWIM_POSTGRES_16_REQUIRED'; END IF;
IF to_regclass('pwim_migration.history') IS NULL THEN
  IF EXISTS (SELECT 1 FROM pg_namespace WHERE nspname NOT IN ('public','information_schema')
             AND left(nspname,3) <> 'pg_')
     OR EXISTS (SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                WHERE n.nspname='public')
     OR EXISTS (SELECT 1 FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public')
     OR EXISTS (SELECT 1 FROM pg_type t JOIN pg_namespace n ON n.oid=t.typnamespace WHERE n.nspname='public') THEN
    RAISE EXCEPTION 'PWIM_UNMANAGED_DATABASE'; END IF;
END IF;
CREATE SCHEMA IF NOT EXISTS pwim_migration;
CREATE TABLE IF NOT EXISTS pwim_migration.history (
  version integer PRIMARY KEY CHECK(version > 0), name text NOT NULL,
  checksum text NOT NULL CHECK(checksum ~ '^[0-9a-f]{{64}}$'), applied_at timestamptz NOT NULL DEFAULT clock_timestamp());
IF EXISTS (SELECT 1 FROM pwim_migration.history h LEFT JOIN (VALUES {expected}) AS e(version,name,checksum)
           ON e.version=h.version WHERE e.version IS NULL OR e.name<>h.name OR e.checksum<>h.checksum) THEN
  RAISE EXCEPTION 'PWIM_HISTORY_MISMATCH'; END IF;
SELECT COALESCE(max(version),0) INTO current_version FROM pwim_migration.history;
IF (SELECT count(*) FROM pwim_migration.history) <> current_version THEN
  RAISE EXCEPTION 'PWIM_HISTORY_GAP'; END IF;
IF {('false' if allow_rollback is None else f'current_version <> {allow_rollback}')} THEN
  RAISE EXCEPTION 'PWIM_ROLLBACK_NOT_AUTHORIZED'; END IF;
IF current_version > {target} AND {('true' if allow_rollback is None else f'current_version <> {allow_rollback}')} THEN
  RAISE EXCEPTION 'PWIM_ROLLBACK_NOT_AUTHORIZED'; END IF;
"""]
    for m in reversed(migrations):
        if m.version <= target:
            continue
        if not m.down:
            body.append(f"IF current_version >= {m.version} THEN RAISE EXCEPTION 'PWIM_ROLLBACK_UNSAFE'; END IF;")
        else:
            body.append(f"IF current_version >= {m.version} THEN\n")
            # Locks stop ordinary DML between the boolean safety check and down
            # SQL. This intentionally requires a maintenance window for rollback.
            body.append("FOR relation IN SELECT c.oid::regclass AS name FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public' AND c.relkind IN ('r','p') ORDER BY c.oid LOOP EXECUTE 'LOCK TABLE ' || relation.name || ' IN ACCESS EXCLUSIVE MODE'; END LOOP;")
            condition = f"SELECT ({m.precondition}) IS TRUE"
            body.append(f"EXECUTE {literal(condition)} INTO STRICT safe;\nIF safe IS DISTINCT FROM true THEN RAISE EXCEPTION 'PWIM_ROLLBACK_PRECONDITION'; END IF;")
            body.extend(f'EXECUTE {literal(s)};' for s in m.down)
            body.append(f'DELETE FROM pwim_migration.history WHERE version={m.version}; END IF;')
    for m in migrations[:target]:
        body.append(f'IF current_version < {m.version} THEN')
        body.extend(f'EXECUTE {literal(s)};' for s in m.up)
        body.append(f'INSERT INTO pwim_migration.history(version,name,checksum) VALUES ({m.version},{literal(m.name)},{literal(m.checksum)}); END IF;')
    block_body = '\n'.join(body)
    delimiter = '$pwim$'
    suffix = 0
    while delimiter in block_body:
        suffix += 1
        delimiter = f'$pwim_{suffix}$'
    return """BEGIN;
SET LOCAL search_path = public;
SET LOCAL standard_conforming_strings = on;
SET LOCAL lock_timeout = '30s';
SET LOCAL statement_timeout = '120s';
SELECT pg_advisory_xact_lock(73472034920001);
""" + f'DO {delimiter} DECLARE current_version integer; safe boolean; relation record; BEGIN\n' + block_body + f'\nEND {delimiter};\nCOMMIT;\n'


def psql_command() -> list[str]:
    executable = os.environ.get('PSQL') or shutil.which('psql')
    if not executable:
        raise MigrationError('psql is required (PostgreSQL 16 client)')
    return [executable, '-X', '-w', '-q', '-v', 'ON_ERROR_STOP=1', '-f', '-']


def execute(script: str, *, env: dict[str, str] | None = None) -> None:
    process_env = dict(os.environ if env is None else env)
    if not (process_env.get('PGDATABASE') or process_env.get('PGSERVICE')):
        raise MigrationError('select a database explicitly with PGDATABASE or PGSERVICE')
    process_env['PGCLIENTENCODING'] = 'UTF8'
    try:
        process = subprocess.run(psql_command(), input=script, text=True, encoding='utf-8',
                                 errors='replace', stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                 env=process_env, timeout=150)
    except (OSError, subprocess.TimeoutExpired) as exc:
        raise MigrationError('psql could not complete; verify connectivity and transaction state') from exc
    if process.returncode:
        code = re.search(r'\bPWIM_[A-Z_]+\b', process.stderr)
        raise MigrationError(code.group() if code else 'database operation failed; check the migration ledger before retrying')


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--directory', type=Path, required=True)
    parser.add_argument('--target', type=int)
    parser.add_argument('--allow-rollback', type=int, metavar='EXPECTED_CURRENT_VERSION')
    args = parser.parse_args(argv)
    try:
        migrations = load_bundle(args.directory)
        execute(build_script(migrations, args.target, args.allow_rollback))
    except (MigrationError, OSError, UnicodeError, json.JSONDecodeError):
        # Never echo paths, connection strings, SQL, or database error details.
        # Known application errors have intentionally non-secret diagnostics.
        exc = sys.exc_info()[1]
        message = str(exc) if isinstance(exc, MigrationError) else 'cannot read a valid migration bundle'
        print(f'migration refused: {message}', file=sys.stderr)
        return 1
    print('migration transaction committed')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())

"""Provision PostgreSQL 16 identities for one explicitly selected dedicated database."""
from __future__ import annotations

import argparse
import base64
import hashlib
import hmac
import os
from pathlib import Path
import re
import secrets
import shutil
import subprocess
import sys


TABLES = ('users', 'sessions', 'conversations', 'friendships', 'conversation_members',
          'messages', 'outbox_events', 'user_sync_events', 'group_operation_receipts')
KINDS = ('migrator', 'core', 'gateway')


class ProvisionError(ValueError):
    def __init__(self, code):
        self.code = code
        super().__init__('database rejected provisioning')


def literal(value):
    return "'" + value.replace("'", "''") + "'"


def identifier(value):
    return '"' + value.replace('"', '""') + '"'


def password(kind, env):
    key = 'PWIM_' + kind.upper() + '_PASSWORD'
    direct, filename = env.get(key), env.get(key + '_FILE')
    if bool(direct) == bool(filename):
        raise ValueError('supply exactly one password environment variable or password file per identity')
    value = Path(filename).read_text(encoding='utf-8').rstrip('\r\n') if filename else direct
    if len(value) < 16 or len(value) > 1024 or any(ord(c) < 32 or ord(c) > 126 for c in value):
        raise ValueError('passwords must contain 16 to 1024 printable ASCII characters')
    return value


def verifier(value):
    # Send a SCRAM verifier, not the cleartext password, through psql stdin.
    salt = secrets.token_bytes(16)
    salted = hashlib.pbkdf2_hmac('sha256', value.encode('ascii'), salt, 4096)
    client = hmac.new(salted, b'Client Key', 'sha256').digest()
    server = hmac.new(salted, b'Server Key', 'sha256').digest()
    b64 = lambda data: base64.b64encode(data).decode('ascii')
    return 'SCRAM-SHA-256$4096:' + b64(salt) + '$' + b64(hashlib.sha256(client).digest()) + ':' + b64(server)


def build_script(stage, database, prefix, env):
    if not re.fullmatch(r'[a-z][a-z0-9_]{0,39}', database) or database in ('postgres', 'template0', 'template1'):
        raise ValueError('select a dedicated lowercase database name (maximum 40 characters)')
    if not re.fullmatch(r'pwim_[a-z][a-z0-9_]{0,23}', prefix):
        raise ValueError('role prefix must be pwim_ followed by a lowercase deployment identifier')
    roles = {kind: prefix + '_' + kind for kind in KINDS}
    values = ','.join('(' + literal(roles[k]) + ',' + literal(k) + ')' for k in KINDS)
    marker = 'PlugWorldIM database identities v1:' + database + ':' + prefix
    sql = f"""BEGIN;
SET LOCAL log_statement = 'none';
SET LOCAL log_min_error_statement = 'panic';
SET LOCAL standard_conforming_strings = on;
SET LOCAL search_path = pg_catalog;
SELECT pg_advisory_xact_lock(73472034920002);
DO $pwim_roles$
DECLARE item record; info record; present integer; target oid;
BEGIN
 IF current_database() <> {literal(database)} OR NOT (SELECT rolsuper FROM pg_roles WHERE rolname=current_user) THEN
   RAISE EXCEPTION 'a superuser connected to the confirmed dedicated target is required';
 END IF;
 SELECT oid INTO target FROM pg_database WHERE datname=current_database();
 SELECT count(*) INTO present FROM pg_roles WHERE rolname IN ({','.join(literal(v) for v in roles.values())});
 IF present NOT IN (0,3) THEN RAISE EXCEPTION 'partial identity set'; END IF;
 IF present=0 AND ({literal(stage)} <> 'bootstrap' OR
    EXISTS(SELECT 1 FROM pg_namespace WHERE nspname NOT IN ('public','information_schema') AND nspname !~ '^pg_') OR
    EXISTS(SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public') OR
    EXISTS(SELECT 1 FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public')) THEN
   RAISE EXCEPTION 'bootstrap requires a new empty dedicated database';
 END IF;
 IF (SELECT datdba FROM pg_database WHERE oid=target) IN
    (SELECT oid FROM pg_roles WHERE rolname IN ({','.join(literal(v) for v in roles.values())})) THEN
   RAISE EXCEPTION 'application and migration roles must not own the database';
 END IF;
 FOR item IN SELECT * FROM (VALUES {values}) AS identities(name,kind) LOOP
   SELECT * INTO info FROM pg_roles WHERE rolname=item.name;
   IF FOUND THEN
     IF shobj_description(info.oid,'pg_authid') IS DISTINCT FROM {literal(marker)} || ':' || item.kind OR
        info.rolsuper OR info.rolcreatedb OR info.rolcreaterole OR info.rolreplication OR info.rolbypassrls OR
        info.rolinherit OR NOT info.rolcanlogin OR info.rolvaliduntil IS NOT NULL OR info.rolconfig IS NOT NULL THEN
       RAISE EXCEPTION 'existing identity is unmanaged or has unsafe attributes';
     END IF;
     IF EXISTS(SELECT 1 FROM pg_auth_members WHERE roleid=info.oid OR member=info.oid) OR
        EXISTS(SELECT 1 FROM pg_db_role_setting WHERE setrole=info.oid) OR
        EXISTS(SELECT 1 FROM pg_shdepend WHERE refclassid='pg_authid'::regclass AND refobjid=info.oid
          AND ((dbid<>0 AND dbid<>target) OR (item.kind<>'migrator' AND deptype='o') OR
               (classid='pg_database'::regclass AND objid<>target))) OR
        EXISTS(SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
          CROSS JOIN LATERAL aclexplode(c.relacl) a
          WHERE n.nspname IN ('pg_catalog','information_schema') AND a.grantee=info.oid) OR
        EXISTS(SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
          JOIN pg_attribute t ON t.attrelid=c.oid CROSS JOIN LATERAL aclexplode(t.attacl) a
          WHERE n.nspname IN ('pg_catalog','information_schema') AND a.grantee=info.oid) OR
        EXISTS(SELECT 1 FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
          CROSS JOIN LATERAL aclexplode(p.proacl) a
          WHERE n.nspname IN ('pg_catalog','information_schema') AND a.grantee=info.oid) THEN
       RAISE EXCEPTION 'identity membership or unrelated ownership/dependency is forbidden';
     END IF;
   END IF;
 END LOOP;
END $pwim_roles$;
"""
    if stage == 'bootstrap':
        for kind, role in roles.items():
            secret = verifier(password(kind, env))
            creation = 'CREATE ROLE ' + identifier(role) + ' LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS'
            sql += f"DO $pwim_roles$ BEGIN IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname={literal(role)}) THEN EXECUTE {literal(creation)}; END IF; END $pwim_roles$;\n"
            sql += 'COMMENT ON ROLE ' + identifier(role) + ' IS ' + literal(marker + ':' + kind) + ';\n'
            sql += 'ALTER ROLE ' + identifier(role) + ' PASSWORD ' + literal(secret) + ';\n'
    else:
        sql += "DO $pwim_roles$ BEGIN IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=" + literal(roles['migrator']) + ") THEN RAISE EXCEPTION 'bootstrap first'; END IF; END $pwim_roles$;\n"
    substitutions = {**{k: identifier(v) for k, v in roles.items()}, 'database': identifier(database),
                     'migrator_literal': literal(roles['migrator']),
                     'core_literal': literal(roles['core']), 'gateway_literal': literal(roles['gateway'])}
    template = Path(__file__).with_name('roles.sql').read_text(encoding='utf-8')
    boundary, grants = template.split('-- AFTER_MIGRATION\n', 1)
    sql += boundary
    if stage == 'grant':
        sql += grants
    for key, value in substitutions.items():
        sql = sql.replace('{{' + key + '}}', value)
    if '{{' in sql:
        raise ValueError('invalid role SQL template')
    return sql + '\nCOMMIT;\n'


def execute(script, env):
    program = env.get('PSQL') or shutil.which('psql')
    if not program:
        raise ValueError('psql is required')
    clean = {k: v for k, v in env.items() if not k.startswith('PWIM_')}
    clean.update(PGCLIENTENCODING='UTF8')
    # Ignore user psqlrc and do not echo statements, even on server errors.
    result = subprocess.run([program, '-X', '-w', '-q', '-v', 'ON_ERROR_STOP=1', '-v', 'VERBOSITY=sqlstate'],
                            input=script, text=True, encoding='utf-8', stdout=subprocess.PIPE,
                            stderr=subprocess.PIPE, env=clean, timeout=120)
    if result.returncode:
        code = re.search(r'ERROR:\s+([0-9A-Z]{5})', result.stderr)
        raise ProvisionError(code.group(1) if code else 'unavailable')


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('stage', choices=('bootstrap', 'grant'))
    parser.add_argument('--confirm-database', required=True, help='existing dedicated database to provision; never created or adopted')
    parser.add_argument('--role-prefix', default='pwim_local')
    args = parser.parse_args(argv)
    try:
        if os.environ.get('PGDATABASE') != args.confirm_database or os.environ.get('PGSERVICE'):
            raise ValueError('PGDATABASE must equal --confirm-database and PGSERVICE must be unset')
        execute(build_script(args.stage, args.confirm_database, args.role_prefix, os.environ), os.environ)
        print('Database identity ' + args.stage + ' committed.')
        return 0
    except ProvisionError as error:
        print('Database identity ' + args.stage + ' failed; SQLSTATE=' + error.code + '.', file=sys.stderr)
        return 1
    except (ValueError, OSError, subprocess.SubprocessError):
        # Exception strings can include secret filenames, connection details or SQL.
        print('Database identity provisioning failed. Check target, managed identities, privileges and local secret inputs.', file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.exit(main())

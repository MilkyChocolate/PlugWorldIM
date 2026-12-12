# PostgreSQL migration runner

This delivery implements the migration mechanism only. It contains **no IM
business schema or production migration manifest**. An absent, empty, incomplete
or inconsistent bundle fails before connecting. Business tables, shared column
contracts and production rollback conditions require a separate reviewed delivery.

## Runtime and connection

Use Python 3.10+ and the PostgreSQL 16 `psql` client against PostgreSQL 16.
No additional Python packages are needed. `PSQL` may specify the absolute path
to the client executable; otherwise it must be on `PATH`.

Supply a deliberately selected database using normal libpq environment variables:
`PGHOST`, `PGPORT`, `PGUSER`, `PGDATABASE`, and optionally `PGPASSWORD`, or a
`PGSERVICE` configuration. Prefer a password file with appropriate OS permissions.
`PGDATABASE` or `PGSERVICE` must be explicitly present; the implicit user-named
database is not accepted. No connection string or password is accepted on the command line. The runner
disables interactive password prompts and user psql startup files, captures
database diagnostics, and emits only fixed application error codes or generic
failure messages. It does not print SQL, database output, connection parameters,
or subprocess exception details. Do not enable external shell tracing of secrets.

```powershell
python contracts/database/migrate.py --directory path/to/reviewed-bundle
```

The selected role must own the managed objects and have the DDL privileges needed
by the reviewed migrations. Application and Gateway roles must not own or modify
the migration ledger. Role provisioning and its acceptance are separate work.

## Bundle contract

A directory contains `manifest.json` and exactly its declared `.sql` files. For
example, a *future reviewed* bundle could have this shape:

```json
{
  "format": 1,
  "migrations": [
    {"version": 1, "name": "im"},
    {"version": 2, "name": "group_operations"}
  ]
}
```

These names are illustrative; this delivery does not provide those SQL files.
Versions must be ordered contiguous integers starting at 1, with maximum 9999.
Names match `[a-z][a-z0-9_]{0,62}`. Files are UTF-8 and named
`0001_im.up.sql`, `0002_group_operations.up.sql`, etc. Symbolic links and
unexpected SQL files are rejected. Do not edit any applied entry, SQL, or rollback
metadata. Add a new version instead. The ledger hashes canonical JSON covering
the format, migration version/name, rollback metadata, and the complete decoded
up/down SQL text (including comments). Text loading normalizes CRLF and CR to LF;
other changes to that SQL text change the checksum. Check
out migration files with consistent LF endings for reproducible review.

SQL is trusted, version controlled and reviewed code, not user input. The runner
intentionally supports a limited interface: ordinary quoted strings/identifiers,
line and nested block comments, `CREATE TABLE`, `CREATE [UNIQUE] INDEX`,
`ALTER TABLE`, `DROP TABLE/INDEX`, `INSERT INTO`, `UPDATE`, `DELETE FROM`, and
`SELECT`. It rejects transaction/session commands, psql commands, `COPY`,
`DO`, `CALL`, function definitions, dollar quotes and backslashes. Separate
statements with semicolons. Use ordinary strings with doubled single quotes;
escape-string syntax is unsupported. Only reviewed objects in `public` are in
scope; qualify object names explicitly with `public`. Do not invoke procedures
or functions with external effects or change privileges/session state through
SQL functions. The allowlist is not a security sandbox for hostile SQL, and does
not establish that a declared rollback is safe. Extend the interface through
review and tests when a real schema requires another statement class.

## Transaction, history and concurrency

One psql session begins one transaction, fixes `search_path` to `public` (with
PostgreSQL's implicit `pg_catalog` lookup), sets standard-conforming strings,
and obtains a transaction advisory lock for this runner in the selected database.
After the lock, it checks history, applies all pending versions and updates
`pwim_migration.history` in that same transaction. A successful message is printed
only after COMMIT. Repeated execution verifies hashes without replaying SQL.
Concurrent runs using this runner serialize; this does not coordinate arbitrary
manual DDL or other migration tools. Deployment must prevent such operations.

A database without a ledger must contain no user objects: objects in `public`,
public functions/types, or any non-system schema cause refusal. Templates or
extensions that add such objects need a separately designed adoption procedure;
there is no automatic baseline or force option. Existing ledger rows must match
the manifest exactly and form a contiguous prefix. Unknown versions, gaps,
changed names or changed hashes fail before migration SQL is executed.

The advisory lock wait is bounded by a 30-second lock timeout; the generated
database block has a 120-second statement timeout and the client a 150-second
deadline. Any SQL error aborts the transaction, including transactional DDL and
ledger changes. The migration SQL runs through PL/pgSQL EXECUTE within the block,
which cannot commit an embedded transaction. A client timeout/connection loss
must be treated as an uncertain result: reconnect and verify/retry the immutable
bundle; the ledger makes a committed run distinguishable from a rolled-back run.
Do not infer rollback from a lost COMMIT response. The runner does not terminate
another session or retry automatically.

## Controlled rollback

Default behavior is upgrade only. A lower `--target` is refused. A reviewed
reversible migration additionally declares this metadata and supplies a matching
`000N_name.down.sql` file:

```json
"rollback": {
  "safe": true,
  "precondition": "SELECT NOT EXISTS (SELECT 1 FROM public.example_table)"
}
```

The precondition is one SELECT returning exactly one boolean row; only true
allows execution. Every intermediate version being removed must have approved
metadata and pass its own check. The operator must explicitly authorize the
**expected current version**, for example:

```powershell
python contracts/database/migrate.py --directory path/to/reviewed-bundle --target 1 --allow-rollback 2
```

This refuses if current version is not exactly 2. Rollback takes access-exclusive
locks on public tables before evaluating conditions and keeps them through commit,
preventing ordinary writes from invalidating the safety check. Use a maintenance
window and stop application traffic; lock acquisition can time out. Conditions
must cover every possible data-loss case, including dependent objects and columns.
The operator authorization cannot override a missing or false precondition. Do
not use `SELECT true` for destructive business rollback or rely on `safe=true`
as proof. This phase demonstrates only test migrations: dropping an empty test
table, or dropping a new column only while all of its values are null. Real
business rollback SQL and its safety proofs remain unimplemented.

## Verification

Offline checks alone:

```powershell
powershell -NoProfile -File scripts/verify-data-migrations.ps1 -OfflineOnly
```

Full acceptance needs a dedicated PostgreSQL 16 **test server**. Select an
administrative connection with CREATEDB privileges, then explicitly enable
disposable-database tests:

```powershell
$env:PWIM_TEST_POSTGRES = '1'
$env:PGDATABASE = 'postgres'
powershell -NoProfile -File scripts/verify-data-migrations.ps1
```

The tests create uniquely named `pwim_migration_test_<random>` databases from
`template0` and register cleanup immediately after creation. They never migrate
the administrative database or inspect existing application data. Cleanup drops
only the generated database, terminating its connections. A killed test process
can leave that named test database behind; remove only identified test leftovers.
Never select a production server for acceptance or fault injection.

Full verification runs offline and real database tests, and returns nonzero for
missing tools, unavailable server, missing opt-in, wrong major version, zero tests,
skipped tests or failed assertions. Standalone commands are also available:

```powershell
python -m unittest discover -s tests/database -p test_migration_runner.py -v
python -m unittest discover -s tests/database -p test_migration_runner_postgres.py -v
```

Database tests cover empty initialization, repeat execution, upgrade with existing
data and constraint enforcement, concurrent serialization, transactional DDL/data
failure, unknown/gapped/modified history, refusal of unregistered nonempty
databases, explicitly authorized rollback, safety refusal and re-upgrade.
No successful runner test establishes compatibility with the pending IM schema,
application roles, Java services, or complete deployment.

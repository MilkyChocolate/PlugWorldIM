# PostgreSQL migration runner

This delivery includes the migration runner and the PostgreSQL 16 IM bundle in
`contracts/database/migrations`: `0001_im` creates eight business tables and
`0002_group_operations` adds group operation receipts. The bundle initializes an
empty database only. An absent, empty, incomplete or inconsistent bundle fails
before connecting. Database roles and complete Java/deployment acceptance are
separate deliveries.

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
python contracts/database/migrate.py --directory contracts/database/migrations
```

The selected role must own the managed objects and have the DDL privileges needed
by the reviewed migrations. Application and Gateway roles must not own or modify
the migration ledger. Role provisioning and its acceptance are separate work.

## Bundle contract

A directory contains `manifest.json` and exactly its declared `.sql` files. For
example, the delivered bundle has these version/name pairs (the actual manifest
also contains rollback safety conditions):

```json
{
  "format": 1,
  "migrations": [
    {"version": 1, "name": "im"},
    {"version": 2, "name": "group_operations"}
  ]
}
```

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
python contracts/database/migrate.py --directory contracts/database/migrations --target 1 --allow-rollback 2
```

This refuses if current version is not exactly 2. Rollback takes access-exclusive
locks on public tables before evaluating conditions and keeps them through commit,
preventing ordinary writes from invalidating the safety check. Use a maintenance
window and stop application traffic; lock acquisition can time out. Conditions
must cover every possible data-loss case, including dependent objects and columns.
The operator authorization cannot override a missing or false precondition. Do
not use `SELECT true` for destructive business rollback or rely on `safe=true`
as proof. The v2 precondition requires every receipt row to be absent; v1 tables
and their data remain intact when returning to v1. The v1 precondition names all
eight IM tables and requires them all to be empty. A request to return from v2
to zero rolls back atomically if either condition fails; no intermediate version
change is retained. The migration ledger is preserved for subsequent re-upgrade.
There is no destructive override or CASCADE. Stop traffic and assess backups and
the retry window before any rollback.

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
`template0` (IM cases use `pwim_im_test_<random>`) and register cleanup immediately after creation. They never migrate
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
python -m unittest discover -s tests/database -p test_im_migrations_postgres.py -v
```

Database tests cover empty initialization, repeat execution, upgrade with existing
data and constraint enforcement, concurrent serialization, transactional DDL/data
failure, unknown/gapped/modified history, refusal of unregistered nonempty
databases, explicitly authorized rollback, safety refusal and re-upgrade.
IM schema tests additionally exercise the actual local UserMapper, SessionMapper
and GatewaySessionMapper SQL on the formal tables, receipt identity boundaries,
message constraints/atomic rollback, Outbox linkage and revocation payloads, and
user-event payload/identity checks. These are SQL compatibility tests; they do not
establish Java application wiring, application role permissions, NATS behavior,
HTTP authorization or full deployment.

## Delivered schema and business obligations

`users` and `sessions` support the existing account SQL. The current client slot
is `DESKTOP`; `refresh_token_hash` is nullable after revocation, unique when
present, and required for an active slot. Replacement updates the slot's session
ID and epoch. Revocation rows deliberately do not reference the mutable current
`sessions.session_id`, so an event can retain the replaced session's ID.

`conversations` uses `DIRECT` and `GROUP`. Direct users are a strictly increasing
PostgreSQL UUID pair; a pair has at most one direct conversation. Group rows have
no direct pair and require a creator/request identity. `friendships` has the same
ordered pair as its referenced direct conversation (a composite foreign key),
preventing self-friendship, reversed pairs and mismatched private chats.
`conversation_members` preserves one row per conversation/user, including departed
members; `left_at IS NULL` identifies active membership. Membership authorization,
friendship checks and rejoining semantics remain business-layer obligations.

`messages` accepts TEXT only and 1..4096 Unicode characters, with UUID identity,
positive sequence and uniqueness by conversation/request and conversation/seq.
The business layer must check sender and body on replay, lock the conversation
before taking/incrementing next_seq, check active membership, and commit message,
sequence and Outbox together before ACK. A foreign key is not authorization.

`outbox_events` permits only the currently defined `message.created` and
`session.revoked` consumers. A message event references the same conversation as
its message and exists at most once per message. A revocation has no message or
conversation reference, aggregate_type=session, aggregate_id=sessionId and exactly
`{sessionId,reason}` with reason LOGOUT, REPLACED or REVOKED. Pending rows have a
(created_at,event_id) partial index. `attempts` defaults to zero and counts committed
successful publication markings in the current delivery SQL; failed transactions
do not increase it. It is not a count of failed network attempts.

`user_sync_events` has a positive BIGINT identity cursor and (user_id,cursor_id)
primary key. Its public types are friend.changed, conversation.changed and
membership.changed; session.revoked is internal and must be excluded from public
state sync responses. Public event payloads require UUID eventId/subjectId, a kind
matching event_type and a numeric positive signed-64-bit revision. Internal
revocation payloads use the same sessionId/reason shape as Outbox.

`group_operation_receipts` stores original target and actual added-member UUID
arrays. Its primary key is (actor_id,operation,conversation_id,request_id); CREATE
also has a partial unique (actor_id,request_id) key, so retrying creation cannot
silently create another group. Different actors have independent request identity.
The DDL checks array shape/non-null items, excludes the actor from targets, and
checks CREATE/ADD set relationships. **Sorting and deduplicating arrays in
PostgreSQL UUID order is a business requirement, not a DDL guarantee.** No arbitrary
member-count limit or SQL helper routine is added. CREATE receipt conversation
identity, current membership/friendship and immutable first-result replay must be
checked by the group transaction. Schema tests intentionally demonstrate that
noncanonical ordering/duplicates need business validation.

## Proposed revision and locking protocol (pending business integration)

The following is the C-owned proposal for #23/#24/#25, not an assertion that all
producers/readers have implemented or other owners approved it. Friendships,
conversations and conversation_members each have revision BIGINT DEFAULT 1 CHECK
>0. DDL does not increment revisions automatically. A visible change must increment
the affected object's revision in the same transaction and copy it to each
recipient's event; replay without a change must not increment or emit a new event.
Proposed subjects: friend.changed uses the direct conversation ID to identify the
friendship pair; conversation.changed uses conversation_id; membership.changed
uses conversation_id and carries the affected userId in the business payload.
Membership revision is scoped to (conversation_id,user_id), so consumers must use
both payload userId and subjectId when comparing it. The exact payload snapshots
and consumer object keys require confirmation before Java/SDK integration.

All producers (including revocation producers) must identify affected users before
cursor allocation, acquire their users rows FOR UPDATE in PostgreSQL UUID order,
then acquire other business rows in a documented consistent table/key order,
perform mutations and allocate events, retaining locks through commit. Readers of
user-state pages must use the same user's lock before establishing the stable
prefix. Under READ COMMITTED, take the lock in a separate statement before the
page SELECT so the page receives a snapshot after preceding writers have committed.
Readers must not lock users after business rows. A single global identity is not
commit order: gaps are legal, and a later cursor must never cause a still-pending
lower cursor for that user to be skipped.

The existing authentication paths are **not yet certified against this protocol**:
login locks user then session, while logout currently locks session before its
revocation writer. Introducing the required user lock in that writer, or even a
user foreign-key check during event insertion, can conflict with concurrent login.
The authentication owner must align logout/refresh/revocation lock order before
cross-module integration. These migrations preserve foreign keys instead of
concealing that risk. A successful DDL/SQL test does not certify the existing Java
logout path, cross-module deadlock freedom, stable-prefix service pagination or
revision projection. Those integrations remain NOT_RUN here.

## Dedicated database identities (PW-02-B)

`provision_roles.py` is the administrator entry point for PostgreSQL 16. It does
not create databases, adopt existing objects or modify Java data sources. Use a
new dedicated database whose owner remains the administrator. The three LOGIN
roles are `<prefix>_migrator`, `<prefix>_core`, and `<prefix>_gateway`; the default
prefix is `pwim_local`. Prefixes must start with `pwim_` and contain only lowercase
letters, digits and underscores. Use a distinct prefix for each database.

| Identity | Explicit authority |
| --- | --- |
| Migrator | Connect, create schemas and public objects; owns migration tables, indexes, identity sequence and ledger; no role or database administration |
| Core | Connect, public schema usage, SELECT/INSERT/UPDATE/DELETE on the nine reviewed IM tables; USAGE on the user-sync identity sequence |
| Gateway | Connect, public schema usage; SELECT only sessions(user_id, client_type, session_id, session_epoch, status, expires_at) and user_sync_events(user_id, event_type, payload, cursor_id) |

Application identities have no database CREATE/TEMP, schema CREATE, DDL, role
membership, migration-ledger access, sequence administration or grant option.
Gateway has no password/refresh-token hash access, table-wide SELECT, business
writes or sequence access. Column access is a database boundary, not row-level
end-user authorization: Core must still enforce account and conversation access.
The migrator is a privileged offline deployment identity, never an application
connection. Database superusers and the administrative database owner remain
trusted; this script does not attempt to restrict them.

Prepare local environment inputs using [roles.env.example](roles.env.example).
The file is a reference, not a script that automatically imports secrets. Supply
exactly one `PWIM_<MIGRATOR|CORE|GATEWAY>_PASSWORD` or corresponding `_PASSWORD_FILE`
for each identity during bootstrap. Files contain one password, with an optional
trailing newline; passwords must be 16 to 1024 printable ASCII characters. No
default password exists. Protect these files with operating-system permissions;
do not place populated files in the repository. An administrator may use a
protected libpq `PGPASSFILE` for its own connection. A libpq passfile has a
different format from a one-password identity file.

Deployment order, with secrets already supplied locally:

```powershell
# Administrator connection to the NEW, already-created dedicated database.
$env:PGDATABASE = 'pwim_local'
$env:PGUSER = '<administrator>'
python contracts/database/provision_roles.py bootstrap --confirm-database pwim_local --role-prefix pwim_local
# Stop immediately on any nonzero exit; do not start applications yet.

# Real migration LOGIN; supply its connection secret through libpq locally.
$env:PGUSER = 'pwim_local_migrator'
python contracts/database/migrate.py --directory contracts/database/migrations

# Restore the administrator connection secret before applying reviewed grants.
$env:PGUSER = '<administrator>'
python contracts/database/provision_roles.py grant --confirm-database pwim_local --role-prefix pwim_local
```

`PGDATABASE` must exactly equal `--confirm-database`; `PGSERVICE` must be unset.
The example omits host/port and connection secrets deliberately: set them locally
for the intended server. Commands return nonzero on rejected configuration,
missing dependencies, unsafe roles/objects or SQL failure. The administrator must
be a superuser. Each provisioning stage changes roles and target ACLs atomically
under an advisory transaction lock. Passwords are converted locally into SCRAM
verifiers and sent through psql standard input, never command-line arguments;
SQL and raw database errors are suppressed in process output. Diagnostic output
contains only the stage and an available SQLSTATE. Server auditing and local
secret-file protection remain administrator responsibilities.

Initial bootstrap requires an empty database with no application schemas,
relations or functions. It creates all three roles together and marks their
database/prefix association. Existing unmarked, partial, inherited, elevated,
member-linked roles or roles dependent on another database are rejected. The
same checks reject per-database role settings and explicit system-table, column
or function grants, as well as direct ACLs on a different database. The
mark is an administrative collision guard, not an authentication credential.
Bootstrap can repeat before or after migration for the same managed deployment,
including password rotation. Re-run `grant` after every migration and before
starting applications; do not treat bootstrap alone as final authorization.

Grant requires the formal nine-table schema, identity sequence and migration
ledger to be owned by the migrator. An administrator-created schema is rejected
rather than automatically reassigned. Unknown schemas/functions, table sets,
owners or third-party grantees require manual review. Repeat grants remove
existing application/PUBLIC table and column privileges, sequence and ledger
access, plus both global and schema-scoped default grants before restoring the
explicit allowlist. PUBLIC database/schema defaults are closed for this dedicated
database. Future tables receive no automatic Core or Gateway grants; adding a
table requires updating the reviewed grant set. An unrelated database or role
must never be used as the deployment target.

Run the isolated acceptance suite with a disposable PostgreSQL 16 administrator
connection and `PWIM_TEST_POSTGRES=1`:

```powershell
powershell -NoProfile -File scripts/verify-db-permissions.ps1
```

The suite creates unique databases and roles, registers cleanup immediately, and
removes only its generated resources. It uses separate real LOGIN connections
and verifies both `session_user` and `current_user`; it does not simulate
authorization using an administrator's `SET ROLE`. It executes the current
Gateway/User/Session Mapper SQL for permissions, including Core commit/rollback,
session replacement/rotation/revocation and identity allocation. This is SQL
authorization evidence, not a Spring/MyBatis application integration test.
Missing opt-in, dependencies, zero tests, skipped tests or failures return nonzero.
The local acceptance instance uses loopback trust authentication: password-based
authentication and production TLS/HBA configuration are **NOT_RUN**. Tests verify
the SCRAM verifier structure and derivation separately. Production Java role
configuration, six-service deployment and cross-module locking remain separate
integration work. PowerShell 5.1 is the verification target; PowerShell 7 is NOT_RUN.

To roll back application access, stop applications and revoke their CONNECT and
object privileges as administrator. Do not drop populated tables or automatically
drop roles/databases. Review dependencies, take a backup, then remove only the
dedicated deployment resources explicitly selected by the administrator. A failed
provisioning stage rolls back its own ACL/role changes; it never rolls back prior
business transactions or migrations.

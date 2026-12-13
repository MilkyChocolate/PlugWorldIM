# Local six-service deployment

This directory configures PostgreSQL 16, NATS 2.10, a one-shot migrator, Java Core,
Java Gateway and Caddy. Infrastructure acceptance is separate from application
integration. Java HTTPS/WSS, production event scheduling and NATS delivery remain
NOT_RUN in this task and are covered by #22.

## Prepare and start

From the repository root in PowerShell:

```powershell
python deploy/prepare-local.py --directory "$env:TEMP/pwim-dev-config"
docker compose --env-file "$env:TEMP/pwim-dev-config/compose.env" -f deploy/compose.yaml config --quiet
docker compose --env-file "$env:TEMP/pwim-dev-config/compose.env" -f deploy/compose.yaml up --build -d
```

The target must be new, below the current user's TEMP or the repository's ignored
`secrets/` directory. Existing files are never overwritten. Keep this directory
private using host filesystem ACLs. On POSIX, the parent directory is mode 0700;
application subtrees are readable by container UID 10001 and are mounted read-only.
Each application receives only its own database password and the shared JWT key.
Administrator and migrator passwords are absent from application mounts. Windows
users must preserve private ACLs on the generated parent directory.

Random credentials are generated once; reuse the same files on restart. Do not
regenerate them against an existing PostgreSQL volume. Compose interpolation
contains paths and port numbers, never password values. Filesystem secrets are local
development secret delivery, not a production secret manager. Never upload runtime
configuration, private CA keys, certificates, volumes or database contents.

PostgreSQL uses SCRAM host authentication. The migrator performs administrator
identity bootstrap, runs the formal migration bundle as `pwim_local_migrator`, then
grants permissions as administrator. Each phase must succeed before the next.
Core uses `pwim_local_core`; Gateway uses `pwim_local_gateway`. Both depend on
PostgreSQL and NATS health plus successful migration completion. A failed migration
exits nonzero and prevents application startup. Never repair failure by granting
superuser permissions to application roles. If initial bootstrap commits but later
steps fail, retain credentials and volume, inspect the ledger, and rerun the same
migration service after correcting the cause.

Only `127.0.0.1:8443` is published by default. Override the port when preparing
configuration so the generated Gateway `publicOrigin` matches the external origin.
No PostgreSQL, NATS, Core or Gateway ports are published. Caddy forwards `/v1/*`,
including WebSocket upgrades at `/v1/ws`, to Gateway; Gateway's current HTTP routes
proxy authentication and user requests to Core. New business HTTP routes still need
Gateway integration by its owner. No Core bypass is configured.

`/__infra/tls-health` returns `caddy-tls-ok` without contacting Java. Caddy's private
loopback HTTP healthcheck verifies only its own process. PostgreSQL uses
`pg_isready`; NATS uses its monitoring health endpoint. These checks do not certify
Java readiness. Java exposes `/__infra/health`, currently checking DB connectivity;
the JRE image provides no agreed HTTP probe tool, so Java container healthchecks are
BLOCKED pending an owner-provided probe in #22. Do not assume curl/wget exists or
interpret a running container as a healthy application.

## TLS trust

Caddy issues a localhost certificate using its internal CA, kept in the persistent
`caddy-data` volume. It does not install trust into the host. Export only the public
CA and explicitly trust it for the client process:

```powershell
docker compose --env-file "$env:TEMP/pwim-dev-config/compose.env" -f deploy/compose.yaml cp caddy:/data/caddy/pki/authorities/local/root.crt "$env:TEMP/pwim-dev-config/root.crt"
curl.exe --cacert "$env:TEMP/pwim-dev-config/root.crt" https://localhost:8443/__infra/tls-health
```

Never use an insecure TLS flag for acceptance. Certificate validation does not
establish that Java routes or WSS binding work; those remain #22 acceptance items.

## Verify and stop

```powershell
powershell -NoProfile -File scripts/verify-deploy-config.ps1 -OfflineOnly
powershell -NoProfile -File scripts/verify-deploy-config.ps1
docker compose --env-file "$env:TEMP/pwim-dev-config/compose.env" -f deploy/compose.yaml down
```

Full verification requires Docker Engine and Compose, builds the migration image,
starts real PostgreSQL/NATS/Caddy, verifies roles using real password authentication,
checks the formal schema and migration ledger, reruns migrations, restarts persistent
services, validates Caddy configuration and trusted TLS, then injects a failing
migration entrypoint in a test-only Compose override to prove applications do not
start. It never starts Java or substitutes fake successful application responses.
Missing tools, zero tests, skipped tests or assertions fail verification. Offline
mode only tests configuration generation and does not claim container acceptance.

Tests generate a unique Compose project and verify project labels before removing
only its containers and volumes. Test configuration remains under TEMP for inspection;
it contains credentials and must stay local. Normal `down` keeps persistent volumes.
Do not use global prune. Destructive schema rollback requires a backup and the
explicit safe-rollback controls described in `contracts/database/README.md`; stopping
containers is not a database rollback.

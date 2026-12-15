# Local six-service deployment

Local Swagger UI is served at `https://localhost:8443/docs/`, with Friends and Groups documents selectable from the page. All required assets are included locally; see [HTTP usage](../docs/http.md) and [resource provenance and restoration](../docs/swagger/README.md). Caddy mounts only the dedicated public UI directory and the two contract files. This static route does not certify the HTTP integration tests or Windows application acceptance.

This directory configures PostgreSQL 16, NATS 2.10, a one-shot migrator, Java Core,
Java Gateway and Caddy. Infrastructure acceptance is separate from application
integration. The original infrastructure-only acceptance below does not certify
Java HTTPS/WSS or production event delivery. Their reproducible integration entry
is described under "Application integration (#22)" below.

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
proxy authentication, user, friend and group requests to Core. No Core bypass is configured.

`/__infra/tls-health` returns `caddy-tls-ok` without contacting Java. Caddy's private
loopback HTTP healthcheck verifies only its own process. PostgreSQL uses
`pg_isready -h 127.0.0.1` to require the final TCP server: PostgreSQL's initialization
entrypoint briefly runs a Unix-socket-only server, which must not release the
migrator's health dependency. NATS uses its monitoring health endpoint. These checks do not certify
Java readiness. Both Java roles have a standard-library image-local probe wired to
Compose healthchecks. It checks `/__infra/health`, currently covering the role's
HTTP process and database connectivity. See "Java readiness probe" below for its
command, time limits and scope.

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

## Application integration (#22)

Use Python 3.10+ with `websockets` providing `websockets.sync.client`, Docker Engine
and Compose. On Windows, start Docker Desktop's Linux engine first. The runner uses
an isolated Docker CLI configuration and its Linux-engine named pipe. On Linux or
WSL, run inside that environment with a working native Docker CLI/engine connection
and Python dependencies; Windows paths cannot be reused as Linux bind mounts.

```powershell
powershell -NoProfile -File scripts/verify-deploy-integration.ps1
```

The equivalent Linux entry is `python3 tests/deploy/test_deploy_integration.py`.
This command always creates a unique disposable Compose project, random loopback
port and fresh private configuration. It builds the actual migration and Java
Dockerfiles, then uses the same Java image for both production roles; a host-built
JAR or substitute server cannot satisfy this check. Image identity and the public
CA SHA-256 fingerprint are printed without credentials. A build or missing
dependency fails the run; zero executed tests is not acceptance.

The eight integration tests check formal migration/role permissions, reuse the
existing `backend/java/verify-deployment.py` HTTPS/WSS scenarios, prove automatic
revocation publication with both the exact session's `published_at` and NATS traffic,
stop NATS and verify pending-then-published recovery, terminate/restart Core, recreate
containers while retaining volumes, and inject migration failure to reject role
startup. They also stop the isolated PostgreSQL to verify both real Java probes and
Docker health become unhealthy and recover, and run the actual Gateway on port 8081
before restoring its public-route configuration. The business script's checks are
included in these eight tests, not an additional independent test count. Gateway database polling can also close a revoked
socket; socket closure alone does not establish NATS publication.

Core and Gateway now default to a 75-second `stop_grace_period`, configurable via
`PWIM_CORE_STOP_GRACE_PERIOD` and `PWIM_GATEWAY_STOP_GRACE_PERIOD`. Docker's default
10 seconds is shorter than Core's default 15-second publisher stop deadline. The
75-second baseline allows two default Spring shutdown-phase budgets of 30 seconds
plus 15 seconds of process cleanup margin. This is a conservative budget for the
current assembly, not a guarantee for arbitrary added phases or custom deadlines.
If changing Spring lifecycle timeouts or the publisher deadline, reassess the full
shutdown path and increase the Compose budget accordingly. The integration runner
rejects less than 75 seconds. An orderly JVM SIGTERM exit (143 or 0) and no OOM are
checked; this does not independently prove shutdown ordering during an active batch.
The Java lifecycle tests provide the separate ordering evidence.

Before removing test resources, the runner verifies their Compose project labels;
it never prunes Docker globally. Normal same-volume recreation retains credentials
and data. Final test cleanup removes only the generated project's volumes. Private
configuration and failure logs remain below TEMP for local diagnosis and must not
be uploaded. No certificates, keys, configuration or database contents belong in
public test evidence.

### Java readiness probe

Both roles use the same production image, including a standalone Java 21 class
compiled after the existing Maven test/build layer. It requires no curl/wget,
application dependencies, configuration files or passwords:

```text
java -cp /app/health-probe HealthProbe
```

The probe makes a GET to `http://127.0.0.1:${PWIM_LISTEN_PORT}/__infra/health`, using
8080 when the variable is absent. Only decimal ports 1–65535 are accepted. It uses
a 1-second connection timeout and 7-second read timeout, disables proxy routing and
redirects, returns 0 only for HTTP 200, and returns nonzero for invalid ports, other
HTTP statuses, unavailable connections or timeouts. It emits no response body or
error details into Docker's stored health output. The endpoint remains private to
the container/network; Caddy does not expose it.

Compose runs this command every 5 seconds, with a 12-second process timeout, 3
consecutive failures before unhealthy, and a 30-second startup grace period. The
outer timeout leaves room beyond the probe's network timeouts for JVM startup.
The endpoint verifies database connectivity, not NATS, Outbox delivery, business
permissions or message/sync readiness. Those require separate real acceptance
scenarios. Health status does not automatically restart a container or replace
successful migration completion as a startup condition.

The #22 handoff includes reproducible server deployment and CA fingerprint/trust
instructions for the desktop owner. Actual Rust/WebView2 or installed Windows client
validation belongs to desktop/final integration and is not a #22 closing condition.
Message/sync acceptance likewise remains with its corresponding tasks.

### Windows client trust handoff

For the actual deployment at `https://localhost:8443` and
`wss://localhost:8443/v1/ws`, export only its public CA using the earlier `compose cp`
command. Verify the SHA-256 certificate fingerprint with the deployment operator
over the agreed channel before configuring trust. On Windows this command prints
the certificate fingerprint, not its private key:

```powershell
$ca = New-Object System.Security.Cryptography.X509Certificates.X509Certificate2 "$env:TEMP/pwim-dev-config/root.crt"
$sha = [System.Security.Cryptography.SHA256]::Create()
try { ([BitConverter]::ToString($sha.ComputeHash($ca.RawData))).Replace('-', '').ToLowerInvariant() }
finally { $sha.Dispose(); $ca.Dispose() }
```

Re-export and re-verify the fingerprint after deleting/recreating `caddy-data`;
container recreation with that volume retained should preserve it. Share only the
verified fingerprint and endpoint in public evidence. Hand over the public
certificate locally, never the CA private key. The integration test trusts the CA
only inside its Python process and does not install system trust. The desktop owner
must separately verify Rust native HTTPS and WebView2 WSS in the isolated Windows
environment, distinguish test-process trust from installed-client/system trust,
and record their actual result in the desktop/final integration task. That client
execution remains NOT_RUN by this server suite and does not block #22 once the
server evidence and handoff are complete. No automatic system certificate
installation is performed by this runner.

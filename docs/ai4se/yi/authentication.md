# Authentication implementation and verification

Owner: Anran-code. Tasks: PW-03-B/C/D/E. Date: 2026-12-12.

The user asked to continue the Java assignment. The implementation adds Core account/session behavior and Gateway authentication transport to the existing two-role application.

Key decisions:

- Keep SQL in role-specific MyBatis XML and use the shared transaction manager. Serialize login on the user row and refresh on the current credential row.
- Hash full passwords before BCrypt; store only refresh credential hashes. Verify token signatures, expiry, client type and the current session epoch.
- Require the event module to join the session transaction through an adapter port. Missing or failed event writes abort replacement/logout; no success fallback is provided.
- Use real PostgreSQL 16 for Mapper, concurrency, JSONB and rollback tests. Use a restricted database role for Gateway. A test event adapter is clearly separated from the pending production Outbox.
- Test HTTP and WebSocket on actual local ports. TLS, deployment migrations and NATS still require their own integration evidence.

AI assistance included implementation, test construction, failure analysis and checking component boundaries. Author self-check verified SQL binding, lock order, error propagation, credential handling and the final diff. Results are recorded in the PR and [Java work log](../../java-work.md); the commit containing this file supplies the implementation evidence.

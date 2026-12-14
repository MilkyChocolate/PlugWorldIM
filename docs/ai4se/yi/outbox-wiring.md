# Core Outbox wiring

Owner: Anran-code. Tasks: PW-03-B/E. Date: 2026-12-13.

The production writer and formal schema are available in main. Core explicitly imports OutboxConfiguration; Gateway remains read-only. Existing isolated authentication tests select their fault-injection adapter explicitly. The new CoreOutboxWiringTest starts the default Core entry without adding configuration, executes the formal DDL and uses real HTTP to verify replacement, logout and rollback at both event inserts.

AI assistance covered wiring, regression tests and review of transaction and role boundaries. The existing Outbox implementation and schema are unchanged. Background publication and NATS delivery remain separate work; persisted events must not be described as delivered notifications. Verification results and remaining integration work are recorded in the PR.

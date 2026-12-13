# Java foundation: implementation and verification

Date: 2026-12-12. Owner: Anran-code. Tasks: PW-01 (Java), PW-03-A and the assembly portion of PW-03-B.

## Goal and decisions

The user requested updating the local checkout and starting the Java role. The implementation keeps one executable JAR with two explicit roles, separate Mapper packages and XML directories, and one shared DataSource per process. Core owns the transaction manager and TransactionTemplate. Gateway's SQL interface contains reads only; PostgreSQL grants still require integration validation.

AI assistance covered component inspection, dependency checks, code changes and automated test execution. The requested scope was kept to Java assembly and its handoff documentation. Authentication endpoints and other members' business services remain separate tasks.

## Verification and limitations

- Bootstrap verification passed; all 15 isolated bootstrap assertions passed.
- JDK 21.0.13.1 and Maven 3.9.15 ran `mvn -B -f backend/java/pom.xml clean verify`: 28 tests, zero failures, errors or skips.
- The same build passed in a clean directory populated only from the Git index: 28 tests, no failures or skips.
- Real Spring contexts verified role-specific Mapper loading and shared DataSource identity.
- HTTP tests and both packaged roles returned 503 when PostgreSQL was unavailable. This checks failure reporting, not database functionality.
- The packaged JAR contained both Mapper XML files and Java 21 application bytecode. Removing XML from an isolated JAR caused startup to fail with exit code 1.
- PostgreSQL queries, database grants, transaction rollback, NATS, Docker and complete HTTPS/WSS authentication are not validated in this batch.

Author self-check covers the final diff, the test results and the remaining acceptance criteria. It is not recorded as independent approval. Implementation evidence is the Git commit containing this file and its PR; runtime results and the next tasks are recorded in [the Java work log](../../java-work.md).

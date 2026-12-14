# Gateway and Core integration evidence

Anran-code owns PW-03. This entry covers 14–15 December 2026. The work used Codex (GPT-6) for implementation, test design, failure analysis and review. The author remains responsible for the changes. The reviews linked here are author self-checks with AI assistance. No independent approval is claimed.

## Requirements

The user asked “继续做乙后面的工作，看看丁的 Outbox 能不能接上了” and later “做完乙所有能做的事”. The first question was whether a closed socket proved that the event had reached NATS. Gateway can close a connection independently after checking PostgreSQL. The acceptance test therefore had to distinguish the two paths. See [the initial delivery test](https://github.com/MilkyChocolate/PlugWorldIM/pull/46) at `935461f` and [the deployment baseline](https://github.com/MilkyChocolate/PlugWorldIM/pull/55) at `1cfbc9b`.

## Design and planning

The existing Core publisher owns the publication attempt. A lifecycle component schedules batches and stops before the transport closes. The implementation reuses the role's connection and limits shutdown waiting to less than Spring's phase timeout. Each Gateway keeps its own subscription and its read-only database check. [PR #57](https://github.com/MilkyChocolate/PlugWorldIM/pull/57) merged as `c019660`. Delivery to each desktop remains a separate acceptance question.

## Implementation

[PR #58](https://github.com/MilkyChocolate/PlugWorldIM/pull/58) at `254369e` locks the user before the session during logout and repeats the identity check after waiting. Putting a user lock inside the writer would have reversed the login lock order. The tests hold the session row in an independent transaction and observe the second HTTP request waiting on the user row. Both orderings failed this observation before the change and passed afterwards.

[PR #62](https://github.com/MilkyChocolate/PlugWorldIM/pull/62) at `0cb7343` checks request size, JSON, credentials and cursor ownership at the sync boundary. When the query component is absent, a 503 leaves the client without a page or new cursor. [PR #63](https://github.com/MilkyChocolate/PlugWorldIM/pull/63) at `1d40eb2` checks the bound session and correlates the Core receipt with the original request. A transport failure can occur after commit. A retry must therefore preserve the request ID.

## Testing and review

The first shutdown test registered its observer after Spring had created the connection. Moving that registration to context initialization let the test verify that polling had stopped while the connection was still open. The corrected suite and packaged regression passed 37 tests. The login and logout change passed 25 targeted tests and three post-merge tests. Sync passed 52 candidate tests and 30 post-merge tests. The message entry passed 32 candidate tests and four post-merge tests. Those runs overlap.

A separate experiment combined the message transaction candidate in [PR #61](https://github.com/MilkyChocolate/PlugWorldIM/pull/61) at `658f54b` with the public entry. The SDK rejected PostgreSQL's text representation of the event timestamp. Passing the persisted Instant as an ISO 8601 string fixed the mismatch in an isolated copy. The experiment used that correction and a temporary Sender registration. Nine tests passed, including disconnect after commit, retry with the same request ID, conflict and rollback. This experiment did not publish the candidate or change the other contributor's branch.

## Delivery

[The Java verification instructions](../../../backend/java/README.md) cover the packaged JAR, PostgreSQL and NATS. [Issue #8](https://github.com/MilkyChocolate/PlugWorldIM/issues/8) tracks CI handoff. The six-service results in [PR #60](https://github.com/MilkyChocolate/PlugWorldIM/pull/60) at `f469e1f` cover an earlier deployment. The production message adapter, recipient delivery, real sync pages and the installed Windows application remain pending in [Issue #5](https://github.com/MilkyChocolate/PlugWorldIM/issues/5) and the corresponding integration tasks.

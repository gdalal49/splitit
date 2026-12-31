# Testing and quality

## Agreed strategy

Use pragmatic TDD. For financial business rules, write failing tests before implementation. For ordinary CRUD and UI behavior, develop with accompanying tests. Keep existing valid tests intact. Target 95%+ coverage in the core financial domain and 80%+ across the backend. CI enforces applicable checks. Coverage measurement rules should be configured explicitly during scaffold work. [Decision 25](DECISIONS.md)

| Level | Tooling and focus |
| --- | --- |
| Pure Java unit tests | JUnit 5, Mockito where useful, AssertJ. Splits and conversions, balance and simplification invariants, state transitions, permissions and locks. |
| Property tests | jqwik. Deterministic results, rounding conservation, bounds, currency precision, sign correctness, zero-sum positions and net-preserving simplification. |
| PostgreSQL tests | Testcontainers. Run Flyway, verify constraints, native aggregate queries, rollback, idempotency and concurrency using real transactions and connections. |
| API/security | MockMvc. DTO validation, Problems, session handling, CSRF, per-resource and nested scope authorization, discovery and export visibility. |
| Architecture | ArchUnit. Domain independence and module boundaries. |
| Frontend | Vitest, React Testing Library and MSW. Form states, preview math, server validation, error messaging, mutation retry and cache updates. |
| Browser and accessibility | Playwright and axe-core. Key account, group, expense, settlement, export and install/offline journeys with keyboard and responsive checks. |
| Contract and delivery | CI validates OpenAPI and generated client, backend/frontend tests, lint/format/type/build checks, dependency scans and deployment/restore smoke checks as introduced. |

## Proposed acceptance scenarios

The collaboration integration tests use authenticated test OpenID accounts and PostgreSQL. They cover exact lookup and projection, recipient-only friend requests, unfriending, group isolation, concurrent last-admin protection, explicit invitation acceptance, admin revocation, and guest claim ownership, conflict, expiry and replay.

Milestone 5 adds exact balance and allocation tests and signed-in PostgreSQL tests for direct and group payments, stale confirmation, retries, guest acknowledgement and reversal, and races with departure and archive. The React browser test checks that a recipient sees the pending balance until the decision succeeds, then reads the updated balance from the API. The [local demo walkthrough](../README.md#run-the-local-demo) uses separate Google accounts and a separate PostgreSQL volume.

Implemented automated suites include:
- Backend (`cd backend && ./mvnw --batch-mode verify`): `ArchitectureTest` (ArchUnit module boundaries), `IdentityFlowTest` (OIDC, password auth, email verification, password reset, Google linking, platform admin/abuse), `CollaborationFlowTest`, `ExpenseFlowTest`, `FinanceFlowTest`, `ExpenseApplicationTest`, `ExpenseAllocationTest`, `ExpenseCsvExportTest`, `BalanceMathTest`, `ExchangeMathTest`, `RateLimitFilterTest`, `CorrelationIdFilterTest`, `IdentitySecurityTest`, and `VapidPushTest`.
- Frontend (`cd frontend && pnpm lint && pnpm build && pnpm test`): Vitest browser-mode suites across all feature modules with MSW and React Testing Library, plus standalone Playwright smoke checks (`node frontend/e2e/smoke.mjs`).

| Slice | Cases to cover |
| --- | --- |
| Identity and guests | Verified email still requires acceptance. An expired, revoked, replayed, wrong-account or forward-used token follows approved behavior. Concurrent claims cannot bind the same guest twice. Historical participant references survive a successful claim. |
| Expenses and FX | A payer outside the split, multiple payers, excluded members, exact and percentage totals, zero-/three-decimal currencies, equal split remainder, unsupported currency, provider outage and actual amount override. Changing cache rows never changes booked amounts. |
| Balance and settlement | A payer report contributes zero until confirmed. Recipient-recorded receipt contributes immediately. Test partial and foreign-currency payment, reject, duplicate submission/confirmation, guest link replay and audited admin self-confirmation for a guest. Registered-recipient admin override fails. |
| Bilateral/mode | Test A→B→C, partial A→C, all-zero debt cycles, exact allocations on multiple paths, stale pending reports across a toggle, and unchanged net balances on switching. |
| Departure and archive | Last admin, zero-net member with bilateral obligations, unresolved payment and payer outside split. Race departure against expense create/edit and reversal. Verify authorized metadata edits for an active financially locked expense and read-only archive behavior. |
| Reversal | Inverse effect and durable history, exact historical conversion/approved allocations, repeat requests, concurrent confirmation and affected departed/archived members. Expected approval paths depend on O-04. |
| Isolation and privacy | Prove no access via another group's IDs, a direct expense, a friend aggregation, a cursor, an export, or platform-admin designation. Apply approved visibility for former members, new members, claims and muted/archived groups. Inspect logs, notifications and offline storage for sensitive records. |
| Recovery | Restore encrypted backup to an isolated environment and check migration, representative history, balance reconciliation and authorization before accepting recovery. |

For approval-dependent cases, keep examples in [Business Rules](BUSINESS_RULES.md) until expected behavior is decided. Add tests to the vertical slice using real API shapes and precise money values.

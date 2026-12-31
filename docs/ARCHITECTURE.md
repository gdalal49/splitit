# Architecture

## Agreed system shape

A private monorepo contains a Java 21 LTS / Spring Boot backend and a React / TypeScript PWA. The backend is one Maven project, one deployment unit and a package-by-feature modular monolith backed by PostgreSQL. Static frontend assets and the browser-facing API share an HTTPS origin in production through Nginx. Background jobs run within the backend initially. [Decisions 16–24, 26–29](DECISIONS.md)

**Request path.** Browser → Nginx → static frontend or Spring Boot → PostgreSQL. Spring Security handles Google OpenID Connect and email-and-password authentication (with pluggable `EmailSender` for verification and password reset). Spring Session JDBC stores sessions in PostgreSQL. The currency module calls Frankfurter v2 through a provider interface. PostgreSQL carries transactional outbox events. A worker uses them for durable in-app notifications and Web Push with VAPID. Production emits ECS structured JSON logs with `X-Request-Id` correlation IDs.

**Internal design.** Use conventional service, repository and web layers for straightforward workflows. Keep financial computation in pure Java. Put explicit transaction boundaries in application services. Use constructor injection, Java records where suitable for DTOs, and split strategies for equal, exact and percentage algorithms. Use provider interfaces for external integrations. Use public module interfaces and application events across boundaries and enforce them with ArchUnit. Spring Data JPA/Hibernate handles ordinary persistence. JdbcClient handles aggregate and set-oriented reads.

**Financial source of truth.** Calculate balances from expense payers, splits, and confirmed settlements, with group and direct-context isolation. PostgreSQL aggregates source rows and pure Java computes simplification. Derive net positions on demand. A persistent balance table, cache, Redis, separate messaging broker and distributed locks are deferred. Consider synchronous projections only if measured workload calls for them. [Business Rules](BUSINESS_RULES.md) · [Database](DATABASE.md)

## Proposed package ownership

| Domain | Responsibility and boundary |
| --- | --- |
| Identity and profile | Accounts, OIDC identities, session lifecycle, profile and account status. |
| Friends and invitations | Exact lookup, requests, link issuance and acceptance, guest linking and claim coordination. |
| Groups and membership | Roles, membership lifecycle and group settings. Coordinate departures and archive checks with the financial write boundary. |
| Expense | Expense header, payer and split lifecycle, validated inputs and recorded conversions. |
| Balance | Context-scoped aggregation and pure calculations for net, bilateral and simplified views. |
| Settlement | Payment recording, confirmation, rejection, reversal and any approved obligation allocation. |
| Currency | Supported currencies and scales, exchange-rate provider and cache, conversion quote calculation. |
| Activity, notification, and export | Durable authorized history, outbox processing, in-app and Web Push delivery, authorized CSV projection. |
| Platform administration | Restricted abuse, suspension and restoration actions and administrative audit records. |

Exact names, package paths and cross-module APIs are implementation proposals. Keep transaction-critical dependencies explicit. Audit evidence for a financial change must commit with that change. Asynchronous notification failure leaves successful financial writes intact and can be retried independently.

## Currency integration

**Agreed.** Frankfurter v2, PostgreSQL rate cache, provider independence, confirmed historical snapshots, custom rate and actual amount overrides. Rates and base amount belong to the individual recorded transaction. Multi-currency-compatible schema and domain from the foundation, with the external provider integration proposed for milestone 6.

**Proposed.** Request/refetch rates using provider, currency pair and effective date. A preview can return date, method/source, amounts and an opaque quote identifier or equivalent validated inputs. At write time check currency, version and validity, then persist the accepted result and allocations together. Keep network I/O outside contested financial write locks where possible. Define quote expiry and controlled fallbacks in the currency slice. [Business Rules](BUSINESS_RULES.md#expense-entry-money-and-foreign-exchange)

## Consistency boundary

Use PostgreSQL READ COMMITTED with optimistic expense versioning and targeted pessimistic locks for critical operations. Every route that can affect the same financial state must cooperate with the same locking protocol, including confirmation, reversal, mode changes, archiving, departures and expense writes. Recheck authorization, active status, mode, versions and eligibility in the write transaction. Persist idempotency state and financial outcome consistently. [Database](DATABASE.md#concurrency-and-write-consistency)

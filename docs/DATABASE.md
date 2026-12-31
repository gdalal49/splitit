# Database design

## Agreed persistence standards

PostgreSQL with Flyway, Spring Data JPA/Hibernate and JdbcClient for complex aggregates. Use UUID primary keys, snake_case identifiers, UTC timestamps, HikariCP, Hibernate DDL generation disabled, and Open Session in View disabled. Use production-shaped PostgreSQL integration tests with Testcontainers. Store amounts as BIGINT minor units and exchange rates as NUMERIC mapped to Java BigDecimal. Use date-only values for expense dates and effective FX dates. [Decisions 18–21](DECISIONS.md)

Expenses, payer and split rows, and confirmed settlement effects are financial source data. Persist source history and reproducible conversion snapshots. Derive balances at read time. Model confirmed payments and durable reversal effects so queries count each economic effect once. Preserve membership references for historical records. An exchange-rate cache refresh has no effect on prior expenses or settlements.

## Identity schema

`V1__identity.sql` creates accounts and provider identities. A provider and subject identify a login, and the account has a separate UUID. The provider row stores the latest verified email when Google supplies one. A database index enforces case-insensitive username uniqueness while the profile keeps the entered spelling. `V2__jdbc_sessions.sql` creates the Spring Session JDBC tables with an index by account principal for device revocation.

## Collaboration schema

Migrations V3 through V7 add friend requests, expense groups, participants, scoped audit events, invitations and email-bound guest claims. PostgreSQL allows one pending or accepted friend relationship per unordered account pair and one active registered participant per account within a group. The participant row also stores visibility for that account. A claim attaches the account to the existing guest participant ID and records the link time separately from guest creation. The database stores the link digest and maintains the group scope of its guest reference.

Group writes acquire the group row lock before checking roles or changing membership, invitations or claims. This serializes competing role changes, revocation and acceptance. A rejected claim leaves every participant row intact. Role, membership and invitation transitions write audit events in the same transaction.

## Expense ledger

Migrations V8 and V9 add categories, context-scoped participant references, expense headers and immutable revisions. Group contexts reference group participants. Direct contexts reference exactly one registered pair and use distinct participant identifiers scoped to that pair. Composite foreign keys prevent attaching payer or split rows from another context. Expense revisions retain the original and base amounts and currencies on the header and allocations. In the base-currency slice these values agree.

An edit appends a revision and advances the expense's current pointer and optimistic version. Each revision captures its actor, operation, timestamp, UUID request key and canonical request digest. The group row or canonical direct friendship pair is locked before financial writes. The request key is scoped by context, actor and operation, and is retained with the revision. An equivalent retry returns the original recorded revision. The ledger preserves old versions, and the expense API displays the current version.

## Balance and settlement ledger

Migration V10 adds settlement reports, original debt allocations, full reversals, scoped guest token digests and settlement audit events. It records group simplification and archive state, participant departure and permanent expense lock status. Current expense revisions supply the expense portion of net balances and original debt. A pending report records its allocation plan and a fingerprint of the balance and mode used to compute it. Confirmation requires the fingerprint to match and gives those allocations financial effect. A full approved reversal removes the original settlement and all its fixed allocations from the balance projection while preserving the records for audit.

Group writes acquire the group lock before financial validation or membership changes. Direct writes acquire the canonical friendship pair lock. Leave and removal check original debt and unresolved reports and reversals under the same lock used for expense edits, confirmation and reversal. A departure permanently flags affected expenses before committing. Balance and eligibility reads use a repeatable transaction snapshot. Guest token decisions consume the token and change the payment or reversal in the same transaction.

## Exchange rates and booked conversion snapshots

V11 stores exchange-rate cache rows keyed by provider, currency pair and observation date. V12 stores immutable quotes with method, rate, optional provider and effective date, original and base amounts, and expiration. An expense revision or settlement references its group-scoped quote. Rates in the mutable cache can be refreshed. Financial reads and reversals use the booked base amounts and allocations. Expense payer and split rows retain original and base amounts on each revision.

## Activity, notifications, credentials, auth tokens, and platform administration (V13–V19)

- `V13__activity_and_notifications.sql`: adds unified ledger activity views, in-app notifications, per-account category preferences, Web Push device subscriptions, and PostgreSQL transactional outbox / push delivery tables.
- `V14__direct_expense_exchange_quotes.sql`: enables reviewed foreign-currency conversion quotes on established direct expense contexts.
- `V15__settlement_audit_guest_id.sql`: stores `guest_id` directly on `settlement_audit` for reliable guest-link acknowledgement attribution.
- `V16__password_credentials.sql`: adds `password_credentials` (`account_id` PK, case-insensitive unique `email`, `{bcrypt}` `password_hash`, `email_verified` defaulting to `false`).
- `V17__remove_group_participant_hidden.sql`: drops the unused legacy `group_participants.hidden` column.
- `V18__auth_tokens.sql`: adds `auth_tokens` storing SHA-256 digests of single-use expiring tokens (`EMAIL_VERIFICATION`, `PASSWORD_RESET`), indexed for active lookup and retention cleanup.
- `V19__platform_admin_and_abuse.sql`: adds `accounts.platform_admin`, `suspended_at`, and `suspended_reason`, plus `abuse_reports` and immutable `admin_audit` tables.

## Proposed logical schema

Names, keys and constraints below are working design. Open decisions must be resolved before choosing migrations that commit to their behavior.

| Record | Relationships and important fields |
| --- | --- |
| Accounts and auth identities | Account ID, display profile, verified email, username, timezone, default currency, status. Identity maps a provider and its stable subject to the account. Spring Session JDBC session tables hold device sessions with age/revocation controls. |
| Friend requests / connections | A requester, recipient or approved guest reference, lifecycle timestamps and current state. Connection uniqueness and canonical direction need definition. |
| Groups and member relationships | Group creator, base currency, simplification setting, archive state. Group participation references an optional account and may hold guest details. Track role and membership lifecycle without breaking historical references. Per-account group hiding has independent storage. |
| Invitations and guest links | Scope and target, inviting actor, optional verified-email match target, token digest, expiry, consumption and revocation. Settlement confirmation tokens use their own narrow scope. |
| Currency and FX cache | Supported currency code and minor units. Rate cache records provider, pair, effective date, fetched timestamp, exact decimal rate and needed source metadata. |
| Expenses | Financial context, description, date, optional notes, category, actor, version and timestamps. Original and base currency/amount plus conversion method, rate, source and date when relevant. Optional reference to cache entry. |
| Expense payers and splits | Expense and participant references with original and converted amounts. Store inputs and resolved amounts sufficiently to reproduce the result and show history. |
| Categories | Predefined database reference rows with stable identifiers and General available as default. |
| Settlements | Context and distinct payer/recipient IDs, state, method, original and accounting amounts/currencies, snapshot, actor, acknowledgement source and timestamp. Keep rejection and reversal lineage and the self-confirmation audit flag. |
| Settlement allocations | V10 stores the affected context, debtor, creditor and amount for each leg. Reversal preserves the original legs and their provenance. |
| Activity and administration audit | Entity/context, action, actor, event timestamp, safe metadata and historical identifiers. Secure administrative audit separately from user-visible activity. |
| Idempotency records | Caller, operation and key, normalized request fingerprint and stable outcome/reference, coordinated with write transaction. |
| Outbox, notifications and push subscriptions | Durable event ID and delivery state, safe event payload or reference, recipient preferences, and per-device subscription lifecycle. |
| Direct expense context | V9 scopes registered direct expenses to one canonical account pair with an independent base currency. Direct guest behavior awaits O-05. |

## Proposed constraints and indexes

- Foreign keys protect source links. Protect scope across links using context-aware constraints where practicable. Use restricting deletion for financial parents and participants. Retain the original actor and parties as privacy policy allows.
- Use uniqueness for provider/subject, normalized username, context membership linking where appropriate, token digest, outbox event identity and idempotency scope. Define verified email and guest uniqueness policies before enforcing them in schema.
- Check positive transaction amounts, allowed statuses, valid reference dimensions, currency consistency and distinct settlement parties. Validate cross-row payer/split totals and minimum-admin rules within the appropriate transaction using approved locking and constraints where possible.
- Candidate access paths are memberships by account and by group/status, expenses by context/date/ID, payer and split rows by expense/participant, settlements by context/status and participant, invitations by token digest and verified target, rate cache by provider/pair/date, and outbox by ready state/retry time. Review indexes with real PostgreSQL query plans. Use stable order plus a unique tie-breaker for cursor pagination.

## Concurrency and write consistency

**Agreed.** READ COMMITTED, expense optimistic locking via `@Version`, idempotency keys for financial writes, targeted pessimistic locking, database constraints and atomic confirmation transitions. Use HTTP 409 for a concurrent modification conflict. Every route affecting the same financial state follows one protocol.

**Proposed.** Serialize conflicting finance and lifecycle operations using a stable context row or equivalent common transaction lock and a documented acquisition order. Combine that with record versions for stale editing. Under the lock, read membership, archive and mode state, confirm versions, apply validation, write financial rows and append activity/outbox/idempotency results. A unique constraint guards against two claims for the same key or token. Test atomic rollback and race interleavings using independent database connections. Define direct-context lock targets after O-05. Avoid lazy persistence queries from controllers and reserve transaction lifetime for database work.

Use Flyway for all changes. During a future rollout, preserve existing rows and old versions where deployment compatibility requires it. Run migrations and recovery tests against restored data before altering financial or privacy-sensitive tables.

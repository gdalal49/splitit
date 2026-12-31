# Implementation roadmap

**Agreed approach.** Deliver backend-led vertical slices. Establish the business rule, database model and API contract, implement and verify the backend, then connect the frontend and finish acceptance checks for that feature. Teach frontend concepts as they first appear. The order below follows the proposed sequence from planning. Multi-currency representation starts in the foundation, and external FX integration is scheduled for milestone 6. [Decisions 26–32](DECISIONS.md)

| Milestone | Slice and completion focus |
| --- | --- |
| 1. Foundation | Markdown documentation, repo scaffold, backend and frontend startup, development PostgreSQL in Compose and basic CI. Establish the module and contract boundaries. |
| 2. Identity | Google OIDC, persistent sessions, provider identity mapping, profile, discovery-ready username settings and device logout. |
| 3. Collaboration | Friend requests, guests and claims, invitations, groups, roles, membership, hide and read paths. Integrate financial eligibility when its rules are ready. Resolve relevant O-02/O-05/O-06 before irreversible schema and authorization choices. |
| 4. Expenses | Group and direct entry, three split strategies, multiple payers, selected participants, category, mutations and deterministic money tests. Resolve relevant O-03/O-05 constraints. |
| 5. Balance and settlement | Bilateral views and simplification, independent group and direct settlements, confirmation and reversal, departure locking and archival eligibility. Resolve O-01/O-03/O-04 and approved privacy projections. |
| 6. Multi-currency | Frankfurter v2, historical cache, manual rate and actual amount options, confirmed snapshots, foreign-currency settlement, original/base display and freshness/fallback rules. |
| 7. Activity and communication | User-visible audit history, transactional outbox, notifications, device preferences and Web Push. Financial slices capture their required audit facts as they land. |
| 8. Responsive PWA | Finish remaining user flows, approved design, accessibility, mobile/tablet/desktop layouts, installation and offline fallback. |
| 9. Production readiness | **Code complete:** platform admin and abuse APIs, scoped formula-safe CSV export, email verification/password reset/account linking, ECS structured logging + `X-Request-Id`, Dockerfiles/Nginx/Compose, encrypted backup & restore drill scripts, Trivy + ArchUnit CI workflow, and Playwright smoke checks. Remaining: close open privacy/retention policy (`O-06`). |
| 10. Public launch | Owner-dependent provisioning: GitHub repo/branch protection, cloud VM, DNS, TLS, GHCR, SMTP/OAuth/VAPID secrets, off-server backup bucket, monitoring alerts, and initial restore drill. |

Every shipped slice owns migrations, contract, authorization, business logic, UI, tests and relevant documentation. Before launch, verify all MVP work in [Product](PRODUCT.md) and release controls in [Deployment](DEPLOYMENT.md). Future features stay in the product backlog. Use [Codex scaffolding prompt](SCAFFOLDING_PROMPT.md) when starting milestone 1.

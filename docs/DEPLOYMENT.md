# Deployment and operations

## Agreed topology

Start on one cloud VM with Docker Compose. Nginx serves the static React build and proxies the same-origin API and authentication routes to the Spring Boot container. PostgreSQL runs in a container with a persistent volume. Use Cloudflare DNS, mandatory HTTPS, GitHub Actions and GitHub Container Registry. Upload encrypted backups to independent off-server storage. Cloud provider selection is deferred. [Decisions 26–30](DECISIONS.md)

Use Spring profiles for local, test and production. Keep secrets out of the repository, build artifacts and diagnostics. Local frontend and backend run natively with a containerized PostgreSQL. Production services are containerized. Java 21 LTS, Node.js LTS, Maven Wrapper and pnpm are the agreed development tools.

## Production artifacts

- Container builds: [backend/Dockerfile](../backend/Dockerfile) and [frontend/Dockerfile](../frontend/Dockerfile) with [frontend/nginx.conf](../frontend/nginx.conf) (SPA fallback, same-origin reverse proxy, security headers, no-store on API/auth, immutable caching for hashed bundles).
- Production Compose stack: [docker-compose.prod.yml](../docker-compose.prod.yml) (internal-only PostgreSQL 17 and Spring Boot backend, Nginx edge).
- Structured JSON logging & correlation IDs: `logging.structured.format.console: ecs` in `application-production.yaml` paired with `CorrelationIdFilter` (`X-Request-Id`).
- Backups & restore drill: [scripts/backup.sh](../scripts/backup.sh) (compressed `age`/`gpg`-encrypted `pg_dump` with optional off-server upload hook) and [scripts/restore-drill.sh](../scripts/restore-drill.sh).
- CI workflow: [.github/workflows/ci.yml](../.github/workflows/ci.yml) (backend `verify` + ArchUnit, frontend OpenAPI drift check + lint/build/test, Trivy scan, Docker image build check).
- Standalone smoke test: `node frontend/e2e/smoke.mjs` against `E2E_BASE_URL`.

## Proposed release sequence

1. In GitHub Actions, run tests, architecture and API contract checks, frontend quality/build checks and dependency scans. After review, publish immutable images to GHCR according to repository policy.
2. Configure the VM, firewall, patching, Docker Compose, registry access, a persistent PostgreSQL volume and production secrets. Keep backend and database service access internal. Configure OAuth redirect URIs, DNS and TLS for the selected domain. Restrict operational health/metrics access.
3. Record the existing image and schema state, check the latest usable backup, deploy the reviewed image and controlled Flyway migrations, and run health and functional smoke tests. Include sign-in and CSRF, a representative finance flow, unprivileged access and installability.
4. Verify startup and observability signals. If smoke checks fail, select a rollback matching the current database schema. Older binaries are usable only with schema-compatible migrations. A verified database recovery is a separately controlled action.

Hosting provider, VM size, storage vendor, TLS certificate provisioning, CI action versions, deploy trigger and secret names remain deployment details to select when needed. Kubernetes and multi-VM operation are outside the initial topology.

## Monitoring and logging

Use Actuator for health, Micrometer for metrics, SLF4J/Logback for structured logs, correlation IDs, error tracking through Sentry or equivalent, and support an external uptime check. Keep financial and administrative activity separate from technical logs. Exclude sensitive user and payment information, cookies, tokens and financial bodies from logs and telemetry. Docker health checks and restart configuration are proposed operating details. Prometheus and Grafana are future additions.

Proposed operating signals are API error/latency, DB availability and disk, latest verified backup age, FX provider failures, and outbox lag or repeated delivery attempts. Configure sanitized error tracking and a means to receive uptime and backup alerts before launch.

## Backup and restore

| Agreed policy | Target |
| --- | --- |
| PostgreSQL backup interval | Every six hours |
| Storage | Encrypted, independent of the production VM |
| Daily retention | 30 days |
| Weekly retention | 12 weeks |
| Restore testing | Monthly |
| Recovery point objective | Six hours |
| Recovery time objective | Two to four hours |

**Proposed runbook.** Take a PostgreSQL logical dump, compress and encrypt it, upload to independent storage and verify successful retrieval and readability. Keep recovery credentials independently recoverable. Alert on missing or failed backups. For a drill, restore to an isolated database, verify schema/migrations and validated representative financial records, run authorization and balance reconciliation checks and record elapsed time. For live recovery, coordinate cutover and validate restored state before serving requests. Data retention for records and privacy requests is tracked separately in [Security](SECURITY.md#privacy-decision-gate).

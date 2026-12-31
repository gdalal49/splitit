# Repository instructions

This monorepo is for a public expense-sharing PWA. The project owner will choose the product name and visual identity.

## Work in vertical slices

Start with the agreed business behavior and contract for the assigned feature. Deliver schema, backend, API, frontend and tests together where applicable. Read the scoped [backend](backend/AGENTS.md) or [frontend](frontend/AGENTS.md) instructions and the relevant specifications. Use [Decisions](docs/DECISIONS.md) to distinguish settled policy from proposals and open questions. When a decision is open, raise it before committing the affected product behavior. Continue independent work within the agreed scope.

## Controlled autonomy

Implement agreed features, add and run their tests, fix in-scope bugs and make routine implementation choices independently. Obtain the project owner's approval before changes to product scope, architecture, dependencies, database design, security policy or unrelated refactors. Obtain explicit authorization before committing, pushing or merging. Follow GitHub Flow with short-lived branches, required pull requests and CI, protected main and Conventional Commits once the repo is configured.

Keep financial writes exact, authorized, transactional and repeat-safe. Preserve snapshots, audit history and financial context boundaries. Introduce no secrets to files, tests, commits or diagnostics. Exercise the normal feature path, retain valid tests and update affected contracts and docs.

In each slice summary, explain what shipped and why, important decisions, newly introduced frontend concepts, checks and results, and known limitations or pending choices.

## Read by task

| Task | Documents |
| --- | --- |
| Scope, terminology and policy | [Product](docs/PRODUCT.md), [Business Rules](docs/BUSINESS_RULES.md), [Glossary](docs/GLOSSARY.md), [Decisions](docs/DECISIONS.md) |
| Backend and contracts | [Architecture](docs/ARCHITECTURE.md), [Database](docs/DATABASE.md), [API](docs/API.md), [Security](docs/SECURITY.md) |
| Frontend and experience | [Frontend](docs/FRONTEND.md), [Design](docs/DESIGN.md), [API](docs/API.md) |
| Quality, operations and scheduling work | [Testing](docs/TESTING.md), [Deployment](docs/DEPLOYMENT.md), [Roadmap](docs/ROADMAP.md) |

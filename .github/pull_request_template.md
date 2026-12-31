## Summary
<!-- What changed and why? -->

## Type of change
- [ ] Feature
- [ ] Bug fix
- [ ] Docs / CI / tooling
- [ ] Schema migration (`V*__*.sql`)

## Checklist
- [ ] Changes stay inside the agreed scope and module boundaries (`ArchitectureTest` passes)
- [ ] Financial writes remain exact, authorized, transactional, and idempotent
- [ ] OpenAPI contract (`backend/src/main/resources/static/openapi.yaml`) and generated TS client (`pnpm api:generate`) are in sync
- [ ] Backend tests pass (`cd backend && ./mvnw --batch-mode verify`)
- [ ] Frontend checks pass (`cd frontend && pnpm lint && pnpm build && pnpm test`)
- [ ] No secrets, `.env` files, or private keys included
- [ ] Relevant docs updated

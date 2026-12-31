# Contributing

Thank you for contributing to SplitIt. Read [AGENTS.md](AGENTS.md) for the full repository workflow and scope boundaries before making changes.

## Workflow

- Follow **GitHub Flow**: create a short-lived feature branch from `main`, open a pull request, and keep `main` protected with required CI checks.
- Use **Conventional Commits** (for example: `feat:`, `fix:`, `docs:`, `refactor:`, `test:`, `chore:`, `ci:`).
- Work in **vertical slices**: keep database migrations, backend logic, OpenAPI contract, generated frontend client, UI, tests, and affected docs aligned in the same PR.

## Local checks before opening a PR

```sh
# Backend (compile, unit + Testcontainers integration tests, ArchUnit, package)
cd backend && ./mvnw --batch-mode verify

# Frontend (OpenAPI client sync, lint, typecheck + build, Vitest browser tests)
cd frontend && pnpm api:generate && pnpm lint && pnpm build && pnpm test
```

If you modified `backend/src/main/resources/static/openapi.yaml`, commit the regenerated files in `frontend/src/shared/api/generated/`.

## Security and secrets

- Never commit `.env` files, OAuth client secrets, SMTP credentials, VAPID private keys, or database dumps.
- See [SECURITY.md](SECURITY.md) for reporting vulnerabilities.

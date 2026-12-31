# Initial Codex scaffolding prompt

Paste the following into the repository's Codex chat when you are ready to start milestone 1.

> Read the root and scoped AGENTS.md files, ROADMAP.md, DECISIONS.md, ARCHITECTURE.md and relevant DATABASE.md, API.md, TESTING.md and DEPLOYMENT.md sections. Inspect the repository first and preserve its Markdown documentation.
>
> Implement only milestone 1, the foundation for the expense-sharing PWA monorepo. Use the agreed Spring Boot single-project Maven backend on Java 21 and React/TypeScript/Vite frontend with pnpm on Node LTS. Establish local PostgreSQL via Docker Compose, Maven Wrapper, environment templates with placeholders, gitignore and basic GitHub Actions verification. Set up the local, test and production configuration boundaries. Use an unbranded startup screen and minimal safe backend startup/health behavior so the setup can be verified end to end.
>
> Confirm versions, any dependencies outside the agreed stack and any schema or security decisions that require approval under AGENTS.md. Keep later financial, auth, guest, direct-context, FX, notification and production deployment workflows for their roadmap slices. Preserve the ability to represent exact amounts, currencies and isolated financial contexts as they are introduced. Do not encode unresolved policies into schema, auth permissions, route contracts or fixtures.
>
> Run the available backend, frontend and local startup checks. Update README.md with the actual commands and prerequisites. Summarize what changed, why and how it was verified, and explain the role of Vite, React and pnpm in plain language. Raise any outstanding decisions. Commit, push or merge only with my explicit authorization.

# Frontend instructions

Follow the [repository instructions](../AGENTS.md). Read [Frontend](../docs/FRONTEND.md), [Design](../docs/DESIGN.md), [API](../docs/API.md), [Security](../docs/SECURITY.md) and the relevant business and testing rules.

- Use React, strict TypeScript, Vite and pnpm. Keep source organized by feature. Use Tailwind and the agreed shadcn/ui/Radix foundations. The design document is provisional and the project owner will select visual identity.
- Use the generated OpenAPI client with a hand-written adapter only as needed. Use TanStack Query for server data, local component state where possible and Zustand only for justified shared client state. Use React Hook Form and Zod as appropriate.
- Preserve minor units and FX rate strings in transport. Keep previews exact and use backend results for balances, permissions, lock states and conversions. Present stale, rejected, pending and completed states clearly. Invalidate affected queries after server-confirmed writes.
- Support keyboard, focus, forms with announced errors and responsive mobile/tablet/desktop use. Keep private API results out of service worker caches. Make installation and offline fallback work without offline financial workflows.
- Test through user actions with Vitest, React Testing Library and MSW. Use Playwright and accessibility checks for critical flows. Explain each newly introduced frontend concept briefly in the slice summary, using this feature as the example.

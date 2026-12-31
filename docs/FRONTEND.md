# Frontend engineering

## Agreed technology and responsibilities

| Area | Stack and use |
| --- | --- |
| Application and build | React with TypeScript and Vite for a static SPA, managed with pnpm on Node.js LTS. |
| UI | Tailwind CSS, shadcn/ui components, Radix accessible primitives, and Lucide icons. Visual decisions are deferred. |
| Navigation | React Router for page and workflow navigation. Backend authorization remains authoritative across routes and deep links. |
| State | TanStack Query for server state, React state for local state and Zustand only when shared client state warrants it. |
| Forms and validation | React Hook Form for input state, Zod for local schema validation, and server errors for authorized business rules. |
| Financial previews | decimal.js for exact decimal previews as appropriate. Preserve API strings for minor-unit amounts/rates and display server-confirmed values. |
| Contract | Generated TypeScript API client from backend OpenAPI. Keep adapters outside generated code and regenerate after contract changes. |
| Offline and installation | Vite PWA with Workbox for the manifest, service worker, app shell, offline fallback and push handling. |
| Quality | ESLint and Prettier, Vitest, React Testing Library, MSW, Playwright and axe-core where appropriate. |

Organize by product feature, with app-level composition and a small shared UI/client layer. Add feature folders when the relevant slice lands. Use the server's current permissions and states to drive UI. Provide progress, errors, empty and stale-data states for each workflow. After a financial mutation, refresh affected expense, balance, settlement, activity and eligibility reads. Until confirmed by the server, display the submission as pending and use a stable key for retry.

## Proposed screen and state coverage

- Sign-in, profile and device sessions. Surface pending invites separately from group history.
- Dashboard with groups and friends, separate currency totals and context breakdown (active and archived groups).
- Group detail with history, members, balance views and permitted actions. Explain what simplified suggestions mean and which view is active.
- Expense entry with context, currency, payer(s), participants, split method and total alignment. Confirm conversion visibly only when needed. Render read-only archived and financially locked states with an explanation relevant to the user.
- Settle up with separate payment report and receipt acknowledgement actions. Show the exact context, parties, original and converted amounts, current status and acknowledgement provenance. Handle rejected, stale and duplicate submissions consistently. Design guest confirmation as a narrowly scoped route.
- Activity, notification preferences and per-device push consent, abuse reporting and export within authorized records.

## PWA behavior

The public experience is online-first and installable on supported mobile and desktop browsers. Cache static assets and an offline fallback. Keep sensitive API routes out of service worker caches. While offline, show a clear fallback and retry affordance. Offline financial reads, offline writes and background expense synchronization are future work. Avoid persisting sensitive query results or drafts by default. Proposed generic push content links to an authenticated route for current details.

Support keyboard navigation, touch targets, usable layouts at mobile/tablet/desktop widths, visible focus and accessible form errors. Test browser and standalone PWA behavior, including session expiry across navigation. See [provisional Design](DESIGN.md) for the scope of the design discussion. As each slice introduces a tool or React concept, explain its role with an example from that feature.


### Milestone 8 implementation

The build adds a manifest and a single Workbox service worker for install, offline navigation and existing Web Push. The precache is limited to built JavaScript and CSS, icons, the manifest and the offline page with its static assets. Application navigations are network-first without caching responses. OAuth and API requests bypass service-worker handling. The offline page reloads its current URL when the user retries.

An open tab observing a disconnect replaces private React screens with an offline notice and discards the in-memory query cache. Reconnection mounts a fresh session check. HTTP 401 responses on signed-in workspace requests also reset the private workspace. Financial mutations have no background queue. The header exposes installation when the browser offers a prompt.

# SplitIt · Milestone 8 design specification

Approved direction · December 11, 2026

SplitIt helps people record shared expenses, understand balances, and record payments made outside the app. Milestone 8 redesigns the existing experience across phones, tablets, and desktops. The design uses the implemented workflows from milestones 1–7 and the existing installable web app and offline fallback.

SplitIt remains a working name. The final name, wordmark, and install icon require a separate branding decision. Use the working name as text in design drafts.

## Approved direction

| Area | Decision |
| --- | --- |
| Personality | Premium but approachable. Use plain, specific language and establish who, what, and where before a financial action. |
| Light theme | Midnight Blue & Sand. Primary `#233B5D`, background `#F8F7F3`, white surface `#FFFFFF`, accent surface `#E0E6EE`, primary text `#17263B`. |
| Type | Self-host Manrope as WOFF2 with a system fallback. Use 400–500 for body, 600–700 for headings and amounts, and tabular numerals for aligned financial figures. Verify that the selected font file supports them. |
| Layout and components | Start from a 4 px spacing grid. Use compact grouped lists, thin borders, selective cards, 8–16 px radii, and minimal shadows. Use solid surfaces. |
| Appearance | Support Light, Dark, and System. Default to System and remember the choice. Use shared semantic tokens for text, surfaces, borders, actions, focus, and status. Verify the contrast of both themes across interactive states. The dark palette and exact breakpoint values are proposed during implementation for design review. |

## Navigation and screen hierarchy

The phone shell keeps **Home**, **Groups**, **Friends**, and **Activity** in one bottom bar. A compact header provides Inbox and account access. On wider screens, the same destinations move into a sidebar when space permits. Inbox provides access to Notifications and Invitations. Activity remains the record of account events. Profile and notification preferences remain reachable from the account and Inbox areas.

Keep existing URLs, browser history, back navigation, sign-in return paths, push and activity links, and public guest links working. A navigation label or destination can change while bookmarked URLs still open their intended screens. Maintain a visible current section and a clear page title, including on entry from a notification. On phones, account for the safe area at the bottom of the screen, zoom, and on-screen keyboards.

| Surface | Proposed screen order and behavior |
| --- | --- |
| Home | Start with Home, then a compact invitation row only when group invitations need a response. Follow with Groups and Direct ledgers as distinct lists. The Inbox shortcut is available in the header. Keep amounts and currencies tied to individual ledgers throughout the product. |
| Groups | Show group names, currency, membership role, and archived state where relevant. Keep existing creation and archived-group discovery. Tapping a group from Home or Groups opens its expense list. |
| Group Expenses | Show the group name and state, local links for Expenses, Balances, and Group details, then the expense action and history. Retain authorized expense creation and editing, pagination, and read-only behavior. |
| Group details | Keep the existing group-details URL. Group members, invitations, and permitted management actions belong here. Keep eligibility reasons beside actions such as Leave, Archive, or Remove participant. |
| Friends and direct ledgers | Keep friend discovery, requests, and established direct histories accessible. A direct ledger opens on Expenses and identifies the friend and applicable currency or read-only state. Provide Expenses and Balances where meaningful. The first direct expense continues to set the ledger currency. |
| Expense detail | Identify the ledger, expense, date, original amount, any booked conversion, payers, split shares, and notes. Explain the edit restrictions if financial fields are locked. |
| Expense entry and edit | Use one screen with amount, payer, and split summaries near the top. Let users expand details, payers, split, and notes in place. Support multiple payers and equal, exact, or percentage splits. Show a live exact preview and keep conversion review explicit before Save when required. Use space beside the form for a review on wider screens when it remains visible and usable as the user edits. |
| Group balances | Keep the named group and base currency visible. Show net positions, then a view switcher for Original debts and Simplified suggestions when available. Default to suggestions when the group has simplification enabled. Otherwise open on Original debts. Show one debt list at a time and keep Payment history directly accessible. Continue to respect existing permissions and applicability of each action in each view. |
| Direct balances | Show the named friend, ledger currency, pair balances, and original debts. Payment history is directly accessible. |
| Payment entry | Use a dedicated screen on phones and a focused panel beside the ledger on wider screens. Above the amount, show the action, ledger name, payer, recipient, and the selected debt view or direct debt. Keep this context visible during currency review and confirmation. Cancel returns to the selected debt and restores focus. |
| Payment history and detail | Use compact rows with payer, recipient, amount, date, status, and short confirmation attribution when supported. Detail carries the payment method, conversion, reversal history, and applicable actions. Preserve record links from Activity and Notifications. |
| Activity, Inbox, and preferences | Activity keeps its actors, timestamps, context, and links. Inbox gives users access to the existing Notifications and Invitations screens with their independent states and actions. Keep notification opt-in explicit. Account access leads to profile, appearance settings, and session actions. |
| Session and public guest links | Keep the guest decision flow scoped to the linked decision. Signed-in invitation claims still require sign-in. Show checking, expired or unavailable, temporarily unreachable, completed, and error states using the distinctions the existing contract supports. |

The Home screen draft used sample data to compare the order of invitations and ledgers. The table above specifies the other screens in reading order. The final name, wordmark, and install icon remain open.

## Shared UI behavior

- Use semantic links for navigation and buttons for actions. Reuse page headers, ledger navigation, compact record rows, status labels, fields, and feedback with the existing React and Tailwind setup. Follow the existing toolkit and installed packages.
- Use explicit verbs for payment reports, receipt acknowledgement, confirmation, rejection, withdrawal, and reversals. Pair status color with words. Name repeated actions for the affected person or record, including for screen readers.
- Give each screen a distinct document title. Preserve keyboard access, the skip link, focus visibility, announced mutation status, and sensible focus after navigation or cancellation. Associate errors with the fields that need correction and make the first affected field easy to reach.
- Keep loading, empty, retry, read-only, archived, locked, and permission states close to the affected content. A supporting query failure should leave any independently available content visible. Distinguish a zero count from an unavailable count.
- Display exact amounts with their currency. Reuse a common formatter that preserves minor-unit strings and works for large values. Use consistent dates and keep booked FX observation dates and provenance visible where relevant.

## Reconnect, financial integrity, and privacy

The backend remains authoritative for access, supported actions, balances, conversion, and financial outcomes. Keep group and direct ledgers independent. Retain the generated OpenAPI client and API schema, exact BigInt calculations, existing settlement and reversal semantics, and all valid tests.

- **Guest links.** When the same tab reconnects, revalidate and automatically restore an eligible guest invitation claim or payment preview. The user still explicitly decides. Keep any recovery state scoped to the open tab and the intended flow. Preserve the existing sign-in handoff for invitation claims. Keep tokens out of logs, caches, and any new persistent storage.
- **Drafts.** Keep an unsaved expense draft in memory for the same tab and restore it after a fresh session check verifies the same account and continued edit access to that ledger and record. Clear it on reload, tab close, sign-out, account change, or loss of access. Show the offline view while disconnected. Revalidate stale data before saving.
- **Interrupted saves.** Treat the outcome as uncertain when a request may have reached the server. Provide a route to inspect the ledger and prevent automatic resubmission. If the user retries the unchanged, unresolved request within the supported session, preserve its idempotency key. A changed payload is a new attempt. Preserve version-conflict recovery on edits.
- **FX expiry.** An expired unsaved quote must visibly require a fresh review and block Save until the required review is current. Re-evaluate on reconnect, when returning to the tab, and at submission. Keep the saved rates and snapshots on booked expenses and payments, including permitted metadata-only edits.
- **Offline data.** Keep authenticated content out of the service-worker cache. Cache only the existing permitted static assets. Keep private records out of the offline view, and keep financial reads and writes online. Preserve explicit push opt-in and generic lock-screen copy.

## Audit acceptance criteria

The audit report and selected archived browser screenshots were inspected against source. Its authenticated screenshots used controlled responses. The implementation also uses controlled responses for browser checks. Live sign-in, live push delivery, and physical-device validation remain open.

| Finding | Acceptance check |
| --- | --- |
| H1 · Guest links lose state | A valid open claim or public decision recovers after offline and reconnect in the same tab. An expired, revoked, or already-used link presents the status supported by the server. Cached private data does not appear offline. |
| H2 · Payment entry lacks context | Each authorized report or receipt shows the ledger, named parties, and selected debt type above the amount at phone and desktop widths. Keyboard users encounter context before the amount and can return to the originating row. |
| M1 · Expired quote appears reviewed | A pending quote that expires while a form is open cannot be submitted as reviewed. The user can refresh the quote. Previously booked records still show their historical snapshot. |
| M2 · Draft disappears | Reconnect restores an unsaved draft only to the same authorized account in the original tab. An interrupted save exposes its uncertainty and reuses a valid retry key when applicable. |
| M3 · Navigation wraps | At 320 and 375 px, the main navigation stays in one row with no page-level horizontal scrolling. The active destination, Inbox, and account access remain recognizable. |
| M4 · Error recovery varies | A transient error provides a retry near the affected section. Authorization failures and unavailable links use the actions applicable to that state. |
| M5 · Ledger context disappears | Group and direct screens retain visible context and stable local navigation, including when opened by a record link or browser history. |
| M6 · Confirmation attribution is missing | Payment rows and details accurately show confirmation source where available. Reversal details show their own recorded source where available. |
| M7 · Action names and error focus vary | Repeated action names distinguish their targets. Split errors link to the relevant controls. Screen titles, focus movement, and announcements work through keyboard and screen reader checks. |
| M8 · Related reads fail together | Balances and payment history recover independently where the contract provides separate requests. List and detail views load only the reference data they need. Where the contract exposes only a list for a deep-linked record, use that existing read. |
| L1–L2 · Presentation varies | Shared tokens and UI patterns keep navigation, financial records, states, and amount and date presentation consistent across signed-in, guest, and offline screens. |

## Proposed implementation plan

1. **Establish the baseline.** After approval, record existing lint, type-check, test, and build results. Verify existing route and deep-link behavior using controlled data. Review the proposed dark tokens, screen widths, and current focus behavior before implementation.
2. **Address the two high-priority journeys.** Recover open guest links with fresh validation. Redesign the payment entry and record history around explicit context and current permissions. Cover accepted, expired, unavailable, pending, and reconnect states.
3. **Build shared foundations and navigation.** Add the semantic theme, locally hosted type, responsive shell, shared fields and feedback, and named ledger headers. Move Home invitations and group entry points into their approved positions. Keep the existing routes and verify return and notification links.
4. **Finish the expense and balance screens.** Introduce in-place expense sections, FX expiry recovery, in-memory draft recovery, debt view selection, and independent data loading where supported. Reuse the existing expense and payment implementations across group and direct ledgers.
5. **Validate and review.** Run existing valid checks and add targeted coverage for regressions not already caught. Verify layouts at 320, 375, 768, and 1440 px, both themes, keyboard and screen reader paths, zoom, long names and amounts, mobile keyboards, and standalone install behavior where available. Confirm the service-worker cache and account changes preserve privacy. Record checks that require a physical device separately.

In the existing frontend, React renders screens and TypeScript checks the data they receive. React Router maps browser URLs to these screens. TanStack Query manages server reads and refreshes them after confirmed writes. Tailwind and the shared stylesheet define appearance. Vite runs and builds the frontend, and pnpm runs project scripts. Vitest and React Testing Library exercise UI behavior, MSW provides controlled API responses, and Playwright and axe support browser and automated accessibility checks.

This milestone covers frontend design and behavior. A backend change, API contract change, new dependency, commit, or push requires separate approval.

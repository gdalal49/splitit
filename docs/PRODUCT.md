# Product requirements

## Purpose and audience

A public, responsive expense-sharing web app for friends, families, roommates and travelers. People can open it from a URL on mobile, tablet or desktop and install it as a PWA. It starts free, with unlimited legitimate expense entries. Future monetization may cover operating costs. Pricing and plans remain open. Start with a simple expense-sharing experience and grow into a feature-rich alternative to Splitwise. The application name and branding are open. [Decisions 01–02](DECISIONS.md)

## First public release

| Area | Agreed capability |
| --- | --- |
| Accounts | Google Sign-In, automatic account creation, persistent sessions, multiple devices and sign-out from all devices. Edit display name, username, default currency and time zone. |
| Friends and guests | Friend requests and a global friends list, exact email or username discovery, email-invited and name-only guests, secure shareable invitation links and account linking after acceptance. |
| Groups | Create groups, invite members, assign admin/member roles, track membership changes, leave or remove after settling obligations, archive and restore. |
| Expenses | Group and direct expenses, equal/exact/percentage splits, multiple payers, selected participants and entry on another participant's behalf. Required description, amount and date, optional notes and predefined category. |
| Currency | Default user currency, one base currency per group, original amounts and currencies, confirmed conversion, automatic historical reference rates, custom rates or actual converted amounts. |
| Balances | Group balances, bilateral debts and original debt views, configurable group simplification, friend breakdowns by context and currency. |
| Settlements | Record externally made payments, confirm receipt, reject reports, support partial and foreign-currency payments, guest confirmation and controlled reversal. |
| Activity | Audited expense, settlement, group administration and platform administration changes. In-app notifications and optional Web Push across devices. |
| Usability | Responsive layout, installation, static shell caching and offline fallback. Transparent states for conversion, settlement and locking. |
| Trust and operations | Correct transactions, secure sessions, resource authorization and abuse limits. Restricted platform administration, abuse reports, CSV export of accessible financial records, monitoring and recoverable backups. |

Acceptance depends on the behavior in [Business Rules](BUSINESS_RULES.md), the visibility rules in [Security](SECURITY.md) and the checks in [Testing](TESTING.md).

## Later releases

Offline financial history and writes, background sync, attachments, AI receipt scanning, itemized/shares/adjustment splits, recurring expenses, custom categories, location tracking, cross-group settlement, email notifications, spending analytics, actual UPI/payment processing, subscriptions, native mobile apps and a platform admin dashboard. Splitwise import is a future candidate. Receipt recording can identify a method such as UPI, bank transfer or cash in the MVP.

## Open before the affected feature ships

Guest ownership, duplicate claims and prior-record visibility, group departure and rejoin behavior, original obligations after simplified payments, reversal authority and interaction with departure, direct expense context and currency rules, and data retention and account deletion. [Open decisions](DECISIONS.md#open-decisions)

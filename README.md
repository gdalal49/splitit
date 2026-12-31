# SplitIt — Expense-sharing PWA

An installable expense-sharing web app and PWA with Google Sign-In, email-and-password authentication, email verification, password reset, explicit Google-to-password account linking, and multi-device session controls. Friends and groups can record shared and foreign-currency expenses, export scoped CSVs, review exact balances, and acknowledge payments made outside the app.

## Repository layout

```text
backend/                 Spring Boot 4 / Java 21 modular monolith, Flyway migrations, Dockerfile
frontend/                React 19 / TypeScript / Vite PWA, Nginx config, Dockerfile, e2e smoke
scripts/                 Local demo runner, encrypted backup & isolated restore drill scripts
docs/                    Product, architecture, database, API, security, and ops specs
.github/workflows/       GitHub Actions CI (tests, ArchUnit, OpenAPI sync, Trivy, Docker build)
compose.yaml             Local PostgreSQL 17 service
docker-compose.prod.yml  Production single-VM Compose stack (Postgres, Spring Boot, Nginx)
.env.example             Local environment settings template
```

## Start here

| Read for | Files |
| --- | --- |
| Product and financial behavior | [Product](docs/PRODUCT.md), [Business Rules](docs/BUSINESS_RULES.md), [Glossary](docs/GLOSSARY.md) |
| System and data | [Architecture](docs/ARCHITECTURE.md), [Database](docs/DATABASE.md), [API](docs/API.md), [Security](docs/SECURITY.md) |
| User experience and quality | [Frontend](docs/FRONTEND.md), [Design](docs/DESIGN.md), [Testing](docs/TESTING.md) |
| Delivery and decisions | [Deployment](docs/DEPLOYMENT.md), [Roadmap](docs/ROADMAP.md), [32 Decisions](docs/DECISIONS.md), [Codex scaffolding prompt](docs/SCAFFOLDING_PROMPT.md) |

## Start the local stack

Install a Java 21 JDK and Node.js 24 LTS. Make sure `JAVA_HOME` and `java` point to the Java 21 JDK and that `node --version` reports `v24.x`. Start Docker Desktop or Docker Engine with a recent Compose version that supports `up --wait`. The commands use a POSIX shell, `openssl`, `curl` and `unzip`.

If you use Homebrew on macOS, you can select these versions in each terminal with the following commands. The install command is only needed once.

```sh
brew install openjdk@21 node@24
export JAVA_HOME="$(brew --prefix openjdk@21)/libexec/openjdk.jdk/Contents/Home"
export PATH="$JAVA_HOME/bin:$(brew --prefix node@24)/bin:$PATH"
```

Install the pinned pnpm version once if you need it. The backend's Maven Wrapper downloads Maven 3.9.12 on first use.

```sh
npm install --global pnpm@10.34.10
```

**1. PostgreSQL.** From the repository root, create `.env` with a generated local database password and start PostgreSQL 17. Keep `.env` between runs so its credentials match the database volume.

```sh
if [ ! -f .env ]; then
  (umask 077 && password=$(openssl rand -hex 24) &&
    sed "s/^POSTGRES_PASSWORD=.*/POSTGRES_PASSWORD=$password/" .env.example > .env)
fi
docker compose up -d --wait postgres
```

**2. Backend.** In a new terminal at the repository root, start Spring Boot with the `local` profile. It reads the root `.env` when launched from `backend/`.

```sh
cd backend
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

**3. Frontend.** In a third terminal at the repository root, install the locked dependencies and start Vite.

```sh
cd frontend
pnpm install --frozen-lockfile
pnpm dev
```

Open the app at `http://localhost:5173/`. You should see the public SplitIt landing page with an interactive split preview and **Sign in** / **Get started** actions (supporting both Google Sign-In and email-and-password accounts). Vite forwards the browser's API, sign-in and health requests to Spring Boot on port `8081`, and Spring Boot checks PostgreSQL on port `5433`. The direct URL and the proxied URL should each return `{"status":"UP"}`.

```sh
curl -fsS http://127.0.0.1:8081/actuator/health
curl -fsS http://127.0.0.1:5173/actuator/health
```

In the `local` profile, email verification and password reset links are written to the backend log with the `[DEV EMAIL]` prefix so you can test them without an SMTP server. In production, set `MAIL_PROVIDER=smtp` and configure `MAIL_FROM` / `SPRING_MAIL_*` in the environment (see [backend/.env.production.example](backend/.env.production.example)).

To stop the local stack, press `Ctrl+C` in the frontend and backend terminals and run `docker compose stop postgres` from the root. The Compose volume retains the database.

## Configure Google Sign-In locally

1. In Google Cloud, open Google Auth Platform for your project and configure its consent screen. If the app is in testing, add the Google account you'll sign in with under **Audience → Test users**.
2. Under **Clients**, create an OAuth client of type **Web application**. Add `http://localhost:5173/login/oauth2/code/google` under **Authorized redirect URIs**. [Google OpenID Connect setup](https://developers.google.com/identity/openid-connect/openid-connect)
3. Add the client credentials to the existing gitignored `.env` at the repository root, keeping its PostgreSQL settings. Replace the placeholders with the values issued for your client.

   ```dotenv
   GOOGLE_CLIENT_ID=replace-with-google-oauth-client-id
   GOOGLE_CLIENT_SECRET=replace-with-google-oauth-client-secret
   ```

4. Restart Spring Boot using the local command above. Visit `http://localhost:5173/` using the same hostname as the registered callback and select **Sign in with Google**. After Google redirects back, you can edit your profile and sign out on this device or on all devices. Test the two logout modes in separate browser profiles or a regular and private window so each has its own app session.

React calls `GET /api/v1/me` to learn whether you're signed in. The browser sends its HTTP-only session cookie and Spring Boot checks the session in PostgreSQL. A `200` loads your profile and a `401` shows the sign-in screen. TanStack Query refreshes that server state when the window regains focus. The client obtains a CSRF token before saving changes or signing out.

The local stack can start before you configure Google. Automated backend tests use a test OpenID provider with signed tokens and PostgreSQL, so verification needs Docker and requires no Google credentials. Live Google verification uses the setup above.

## Try collaboration with two accounts

1. Sign in as each account in separate browser profiles and save distinct usernames. If your Google app is in testing, add both accounts as test users.
2. As the first account, use **Friends** to find the second by exact username or verified email and send a friend request. In the second profile, open **Friends** and accept it.
3. As the first account, create a group in **Groups**, choose its base currency and use the exact account lookup in the group's **Invitations** section to invite the second account. In the second profile, open **Invitations**, review the group name and inviter, and accept. The group then appears under **Groups**.
4. To try a guest claim, use a group the claimant hasn't joined. A member adds a named guest and an admin issues a link for the guest's Google email. Share the link directly with the guest. It expires after seven days and requires explicit acceptance from the account with the matching verified email.

Group admins can change roles and revoke pending invitations. The group directory uses **Active** and **Archived groups** views.

## Try expenses

Open a group and select **Group expenses → New expense**. Choose each payer and enter their amount, then choose the split participants separately. Select Equal, Exact amounts or Percentages. The form previews the split in the group's currency. When you save, the server checks payer and split totals again. An expense author or group admin can edit an expense. Current group members can view it and read its notes.

For a direct expense, open **Friends → Expenses** next to a registered friend. Choose a base currency when recording the first expense in that context. Both accounts can view the entries and each can edit the expenses they authored.

## Run the local demo

The demo uses the existing [local Google Sign-In setup](#configure-google-sign-in-locally) and a dedicated Docker Compose project and volume named `splitit-demo` and `splitit-demo_postgres-data`. Its database is `splitit_demo` on port `55433` and its backend is on port `8083`. Stop any Vite server already running on port `5173` so the demo can use the registered Google callback. Use the repository root in each terminal.

| Terminal | Command |
| --- | --- |
| PostgreSQL | `./scripts/demo database` |
| Backend | `./scripts/demo backend` |
| Frontend | `./scripts/demo frontend` |

Open [the local demo](http://localhost:5173/). The frontend command builds the installable app and serves it on the same localhost origin used for Google Sign-In. The backend seeds the eight groups on first startup. Restarting preserves your account links and the actions you've taken.

Sign in with each real Google account in a separate browser profile, go to **Profile** and save a distinct username. If your Google OAuth app is in testing, add each account under **Audience → Test users**. Run these from the repository root, substituting the usernames you saved in the app.

```sh
./scripts/demo link A YourPayerUsername
./scripts/demo link B YourRecipientUsername
./scripts/demo link C YourThirdUsername
```

Refresh **Groups** in each browser profile. A is the payer and group admin, B is the registered recipient in the two-person scenarios, and C is the other endpoint in the simplified scenario. With two accounts, link A and B first. A can inspect all eight demo groups, and a third account is only required to act as C. Repeating the same link command is safe. Each Google account can occupy one slot.

| Group | Account and action | Expected result |
| --- | --- | --- |
| **Demo · Pending confirmation** | As B, open **Balances and settlements → Payment history** and select **Confirm receipt** for INR 40.00. | A initially owes B INR 100.00. Confirmation leaves INR 60.00. |
| **Demo · Partial payment** | As A, select **Report payment** under **Original debts**, enter INR 10.00 and a method, then submit. As B, confirm the new report. | The seeded receipt already leaves INR 60.00 outstanding. The new receipt brings it to INR 50.00. |
| **Demo · Rejected payment** | As A or B, view the rejected INR 25.00 report. To repeat the flow, A reports a new amount and B selects **Reject payment**. | A still owes B INR 100.00. |
| **Demo · Simplified settlement** | As A, select **Turn simplification off**. For a reversal, A requests it on the INR 60.00 payment and C selects **Approve reversal**. | After the mode change, A owes B INR 40.00 and B owes C INR 40.00. Approval restores both INR 100.00 debts. |
| **Demo · Blocked from leaving** | As B, inspect **Net balances**, then return to the group and inspect **Group membership and archive**. | B's net is INR 0.00. **Leave group** stays disabled because B still has original debts. |
| **Demo · Guest receipt** | As A, select **Create guest receipt link** on the INR 40.00 report. Open the URL in a signed-out browser and confirm. | The guest sees only the payer and payment amount. A then owes Mina INR 60.00, and the used link becomes unavailable. |

### Try multi-currency conversion

Open **Demo · Multi-currency trip** as A. The group uses INR and starts with A owing B INR 860.00 for a USD 10.00 expense. Existing A and B account links carry over when the demo backend restarts.

| Method | Walkthrough |
| --- | --- |
| Automatic rate | Under **Group expenses → New expense**, use USD 10.00 and January 15, 2025. Select B as payer and A as the split participant. Choose **Automatic rate**, click **Review conversion**, check the Frankfurter effective date and INR total, then save. |
| Custom rate | Create another USD 10.00 expense with the same participants. Choose **Custom rate**, enter `86` INR per USD, then review and save the INR 860.00 conversion. |
| Actual amount paid | Under **Balances and settlements → Original debts**, as A report a USD 2.00 payment to B. Choose **Actual amount paid**, enter INR 170.00, review and submit. As B, open payment history and select **Confirm receipt**. The INR balance falls by 170.00. |

### Try notifications with two accounts

1. Sign in as A and B in separate browser profiles and link their slots as shown above. Use **Demo · Notifications**. A starts out owing B INR 100.00.
2. In B’s session, open **Notifications → Notification preferences**. Keep **Payments and reversals** on. To also test browser push, configure VAPID below, select **Enable push on this device**, and allow the browser prompt.
3. In A’s session, open the group and select **Balances and settlements → Report payment** under **Original debts**. Report INR 10.00 using any payment method. The pending report leaves the balance unchanged.
4. In B’s session, open **Notifications**. The report appears within a few seconds while the tab is open. Select **Reported a payment** to open the individual payment, then **Confirm receipt**. Use **Mark as read** in the inbox to clear its unread status. A receives the confirmation, and **Activity** records both actions.
5. With browser push enabled, a generic system notification opens B’s notification center. The inbox and the payment link require a signed-in account with current access. Repeat with another partial amount while the group has an outstanding debt.

### Try the mobile layout, installation, and offline fallback

1. In Chrome on the Mac, open [the local demo](http://localhost:5173/), open DevTools, and toggle the device toolbar. Try widths of **375 px**, **768 px**, and **1440 px** to see the phone, tablet, and desktop layouts. Sign in, open **Home**, and select **New expense** next to a group. The split review comes before Save on a small screen and sits beside the form on wider screens.
2. In a normal Chrome window, use **Install app** if it appears in the header, or the browser’s install control. Open the installed app in its standalone window. Browser install controls vary. [Installation and browser support](https://developer.mozilla.org/en-US/docs/Web/Progressive_web_apps/Guides/Making_PWAs_installable)
3. Open a group online first to let the service worker initialize. In DevTools, set **Network → Offline**. The open app hides private screens. Reload the group URL to see the separate offline page. Restore **Online**, then choose **Try again**. The app checks the current session before displaying records.
4. A physical phone cannot use the Mac’s `localhost` URL. For a phone install, use an HTTPS app origin reachable from the phone and register that origin’s exact Google callback. For this local-only demo, Chrome’s device toolbar uses the existing setup on the Mac.

To stop the demo, press `Ctrl+C` in the frontend and backend terminals and run `docker compose --project-name splitit-demo stop postgres` from the root. The demo volume retains its data.

## Configure Web Push locally

In-app notifications work with the default configuration. To enable browser push, generate a P-256 key pair for this installation. The public key must be the uncompressed point and the private key must be PKCS#8 DER. Encode both with unpadded Base64URL. Put the values in the existing gitignored root `.env` and restart the backend.

```dotenv
VAPID_PUBLIC_KEY=replace-with-base64url-uncompressed-p256-public-key
VAPID_PRIVATE_KEY=replace-with-base64url-pkcs8-p256-private-key
VAPID_CONTACT=mailto:replace-with-a-real-contact-address
```

For example, these commands print values to copy into `.env` from a private terminal. Keep the private key out of chat and source control.

```sh
(
  umask 077
  vapid_dir=$(mktemp -d)
  trap 'rm -f "$vapid_dir/key.pem"; rmdir "$vapid_dir"' EXIT
  openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out "$vapid_dir/key.pem"
  printf 'VAPID_PUBLIC_KEY='
  openssl pkey -in "$vapid_dir/key.pem" -pubout -outform DER | tail -c 65 | openssl base64 -A | tr '+/' '-_' | tr -d '='
  printf '\nVAPID_PRIVATE_KEY='
  openssl pkcs8 -topk8 -nocrypt -in "$vapid_dir/key.pem" -outform DER | openssl base64 -A | tr '+/' '-_' | tr -d '='
  printf '\n'
)
```

Use `http://localhost:5173` locally and HTTPS for deployments. The browser must support Web Push and be able to reach its push provider. Use separate browser profiles for separate accounts. **Disable push on this device** removes only the current registration. Signing out unlinks the current registration, while **Sign out on all devices** unlinks every registration for that account. Enable push again after signing back in or after rotating keys. On key rotation, first disable push in the app if it still shows the device as subscribed. [Push API browser requirements](https://developer.mozilla.org/en-US/docs/Web/API/PushManager/subscribe)

## Run the checks

From the repository root, with Docker running, verify the backend against a separate PostgreSQL container started by Testcontainers.

```sh
(cd backend && ./mvnw verify)
```

Install Chromium once for the browser tests, then run the frontend checks. `pnpm build` type-checks the project and writes the static build to `frontend/dist/`.

```sh
cd frontend
pnpm install --frozen-lockfile
pnpm api:generate
pnpm exec playwright install chromium
pnpm lint
pnpm test
pnpm build
```

With the local stack running, you can also run the standalone Playwright smoke test:

```sh
cd frontend
E2E_BASE_URL=http://localhost:5173 node e2e/smoke.mjs
```

The `local` profile uses the Compose database. The `test` profile gets its connection from Testcontainers. The `production` profile takes settings from the process environment, exposes only `/actuator/health` with `show-details: never`, and emits ECS structured JSON logs with `X-Request-Id` correlation IDs. Use an HTTPS callback with the app origin in production. The variable names are in the [production template](backend/.env.production.example).

GitHub Actions ([.github/workflows/ci.yml](.github/workflows/ci.yml)) runs backend verification (including ArchUnit boundary rules), OpenAPI client drift checks, frontend lint/build/tests, Trivy vulnerability/secret scanning, and container image build checks on pull requests and pushes to `main`.

See [CONTRIBUTING.md](CONTRIBUTING.md) and [SECURITY.md](SECURITY.md) for contributor workflow and vulnerability reporting.

The [backend OpenAPI file](backend/src/main/resources/static/openapi.yaml) is the contract used by `pnpm api:generate`. With the local backend running, Swagger UI serves that contract at `http://localhost:8081/swagger-ui.html` (disabled outside local development). Vite serves the frontend during development and bundles it for production. pnpm installs the dependency versions recorded in the lockfile.

# Maney

Personal finance and portfolio tracker for a couple of users: accounts, income and expenses, investments,
and net worth over time. Self-hosted, reachable from phone and PC.

- **Backend:** Spring Boot 4.2, Java 25, PostgreSQL 19, Flyway (`backend/`)
- **Frontend:** React 19 + Vite + TypeScript + Mantine, Italian/English, installable as a PWA (`frontend/`), served
  by the backend in production
- **API:** everything under `/api`, session cookie + CSRF (`X-XSRF-TOKEN`), errors as RFC 9457 problems

## Run it locally

Requirements: Docker, Java 25 (or run Maven in Docker), Node 24.

```bash
docker compose -f docker-compose.dev.yml up -d   # Postgres on localhost:5432
cd backend && ./mvnw spring-boot:run             # API on :8080, profile "dev"
cd frontend && npm ci && npm run dev             # UI on http://localhost:5176 (proxies /api to :8080)
```

In the `dev` profile, `dev@maney.local` is allowed to register. Use another email by setting
`MANEY_REGISTRATION_ALLOWED_EMAILS`.

Tests (they start Postgres in Docker through Testcontainers):

```bash
cd backend && ./mvnw verify
cd frontend && npm run lint && npm run build
```

## Deploy (one small server, private over Tailscale)

The app is reachable only from your own devices through [Tailscale](https://tailscale.com): nothing is published
on the public internet, so no domain is needed.

For a Debian machine at home, follow [deploy/README.md](deploy/README.md): one script prepares it, and every
merge on `main` that passes CI is deployed automatically. The steps below are the manual version for any server.

1. On the server: install Docker and Tailscale (`tailscale up`). Allow SSH by key only.
2. Clone the repo and create `.env` from `.env.example`:
   - `DB_PASSWORD`: generate it with `openssl rand -base64 32`
   - `MANEY_REGISTRATION_ALLOWED_EMAILS`: the emails of the two users
3. `docker compose up -d --build`. The app listens on `127.0.0.1:8080` only.
4. Expose it to your tailnet with HTTPS: `tailscale serve --bg 8080`. Open
   `https://<server-name>.<your-tailnet>.ts.net` from any device logged into Tailscale.
5. Register both users, then empty `MANEY_REGISTRATION_ALLOWED_EMAILS` and run `docker compose up -d` again
   to close registration.

## Import the spreadsheet

1. In Google Sheets open the **Log Entrate/Uscite** tab and choose File → Download → CSV.
2. In Maney open **Altro → Importa** (`/import`) and pick the file. Nothing is saved yet: you see how many
   movements would be imported, which accounts and categories would be created, the net change per account, and any
   row that must be fixed in the sheet first (shown with its row number).
3. Fix those rows, download again, then press **Importa**. The import is all-or-nothing, and importing the same file
   again only adds rows that are new.
4. The sheet has no opening balances: set each account's real balance once (**Conti → ⋮ → Imposta saldo**).
   Maney adds an adjustment for the difference.

### Investment transactions

1. Create the broker's cash account (EUR) in Maney first.
2. Download the **Log Transazioni** tab as CSV, open the "Investimenti (Log Transazioni)" section of the import page,
   pick the cash account and the file. The preview shows the trades, the instruments that will be created (matched
   by ISIN) and the resulting positions. Every sell gets a warning: the sheet has no withheld taxes, so check its
   amount.
3. Press **Importa**. Same rules as above: all-or-nothing, re-imports only add new rows.

Backups: run a nightly `docker compose exec db pg_dump -U maney maney | gzip` and store the file off the server
(`deploy/maney-backup.sh` does it on the home server).

## Prices

Prices come from Deutsche Börse's free delayed trade data (Xetra, then Frankfurt and Tradegate), by ISIN, about
15 minutes late. Maney fetches live prices only while someone has the app open, at most about once a minute, and
politely (a small download budget per refresh, 5 seconds between requests to the same site). ECB exchange rates are
loaded the same way. Besides that, every hour of market hours on weekdays (08:30 to 22:30 Europe/Rome), and at startup
if the server was off, it refreshes every instrument's price on its own; the 22:30 run, after the close, stores each
trading day's closing price. Settings, all optional:

- `MANEY_MARKET_DATA_ENABLED=false`: no outbound calls at all (offline development).
- `MANEY_PRICE_PROVIDER=yahoo`: switch provider (Yahoo currently refuses automated requests, so keep the default).
- `MANEY_REFRESH_CRON`: when the scheduled refresh runs (a Spring cron in Europe/Rome, default
  `0 30 8-22 * * MON-FRI`, every hour of market hours); `-` turns it off.

Instruments are shared, one per ISIN, and filled in by the server (docs/shared-instruments.md): you add one by ISIN
and choose only its tax rate and treatment. Daily prices since 2024 come from justETF's price history, by ISIN: every
instrument loads them by itself (after it is added, at startup and on the scheduled run), and they only fill days that
have no price yet, so prices Maney already stored are never replaced. The "Storico Patrimonio" import keeps only your
monthly reference figures; it no longer stores prices.

## Project layout

```
backend/   Spring Boot app: one package per feature (user, ledger, importer, illiquidasset, portfolio)
           + config, security, common
frontend/  React app: src/api (HTTP client), src/pages, src/components, src/i18n, src/types
docker-compose.yml       production stack (db + app)
docker-compose.dev.yml   local development database
```

See [CLAUDE.md](CLAUDE.md) for code conventions.

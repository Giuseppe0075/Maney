# Maney

Self-hosted personal finance and portfolio tracker for a household: accounts, income and expenses, budgets,
investments and net worth over time, in one app you run on your own small server and reach from phone and PC.

It started as a replacement for a personal Google Sheet ("Situazione Patrimoniale") and is built for a handful of
users with fully separate data. The interface is in Italian and English.

## Features

- **Ledger**: accounts in any currency, income, expenses and transfers as double-entry postings, categories and
  tags, balances always derived from the postings.
- **Quick add**: an installable PWA with a fast entry form for the phone.
- **Bank imports**: CSV statements with a per-row review, a Revolut preset, saved column mappings, duplicate
  detection and category rules learned from your choices (optional AI suggestions, see
  [docs/jev-suggestions.md](docs/jev-suggestions.md)).
- **Investments**: ETFs, ETCs and shares by ISIN. Prices, history and fund breakdowns are fetched by the server and
  shared between users. Each user sets only their own tax rate and tax treatment.
- **Reporting**: net worth, monthly history, cash flow, gains gross and net of tax (Italian rules), return on the
  money invested over any period.
- **Planning**: recurring transactions, budgets with rollover, allocation goals with contribution advice.
- **Analysis**: breakdowns by country, region, sector and currency, and value over time from one day to all history.
- **Three pages**: what you own and where it is heading, where the money goes, how the investments do. The app reopens
  where you left it.

## Tech stack

| Part     | Technology                                                                         |
|----------|------------------------------------------------------------------------------------|
| Backend  | Java 25, Spring Boot 4.2, PostgreSQL 19, Flyway (`backend/`)                        |
| Frontend | React 19, TypeScript, Vite, Tailwind, Base UI, TanStack Query, d3, PWA (`frontend/`) |
| API      | JSON under `/api`, session cookie + CSRF header, errors as RFC 9457 problem details |
| Tests    | JUnit with Testcontainers (real Postgres), Vitest                                   |

In production the backend serves the built frontend, so the whole app is one container plus Postgres.

## Getting started

Requirements: Docker, Node 24, and Java 25. Without a local JDK, run Maven in Docker with `scripts/mvn-docker.sh`.

```bash
git clone https://github.com/Giuseppe0075/Maney.git
cd Maney
docker compose -f docker-compose.dev.yml up -d     # Postgres on 127.0.0.1:5432
```

Then, in two terminals:

```bash
cd backend && ./mvnw spring-boot:run               # API on :8080, "dev" profile
```

```bash
cd frontend && npm ci && npm run dev               # UI on http://localhost:5176, /api proxied to :8080
```

Open http://localhost:5176 and register with `dev@maney.local`, the email the `dev` profile allows. To work offline
or avoid calling the price sites, start the backend with `MANEY_MARKET_DATA_ENABLED=false`.

### Running the checks

```bash
cd backend && ./mvnw verify                        # or: scripts/mvn-docker.sh verify
cd frontend && npm run lint && npm test && npm run build
docker build -f backend/Dockerfile .               # the production image (builds the frontend too)
```

The backend integration tests start Postgres through Testcontainers, so Docker must be running. `verify` also checks
formatting: run `./mvnw spotless:apply` first.

## Configuration

Every setting has a default for development. In production, settings come from environment variables, usually
through a `.env` file next to `docker-compose.yml` (start from [.env.example](.env.example)).

| Variable                            | Purpose                                                                          |
|-------------------------------------|----------------------------------------------------------------------------------|
| `DB_PASSWORD`                       | Database password (required in production).                                      |
| `DB_USERNAME`, `DB_URL`             | Database user and JDBC URL.                                                      |
| `MANEY_REGISTRATION_ALLOWED_EMAILS` | Comma-separated emails allowed to register. Leave empty to close registration.  |
| `MANEY_DEMO_EMAILS`                 | Demo accounts for showing the app (they may register too); Impostazioni resets them to made-up data. |
| `MANEY_MARKET_DATA_ENABLED`         | `false` turns off every outbound call (prices, FX rates, history, breakdowns).  |
| `MANEY_PRICE_PROVIDER`              | `google-finance` (default, Deutsche Börse as fallback), `deutsche-boerse` or `yahoo`. |
| `MANEY_REFRESH_CRON`                | When the scheduled price refresh runs (Spring cron, Europe/Rome); `-` turns it off. |
| `MANEY_SESSION_TIMEOUT`             | How long a login lasts (default `3650d`).                                        |
| `MANEY_JEV_API_KEY`                 | Optional key for category suggestions on bank imports; empty turns them off.    |

## Market data

- **Instruments**: shared, one per ISIN, and filled in by the server. A user adds an ISIN; Maney finds its name,
  type and listing (a EUR listing when there is one) from justETF ([docs/shared-instruments.md](docs/shared-instruments.md)).
- **Prices**: from Google Finance, with Deutsche Börse's free delayed trade data as fallback. They refresh about
  once a minute while someone has the app open, and every hour of market hours on weekdays. Requests to each site
  are spaced 5 seconds apart.
- **History**: daily prices since 2024 come from justETF's price history.
- **FX rates**: ECB reference rates.

All of these are free public sources used politely for personal use. A contribution must not add a paid API or
heavier traffic without discussing it first.

## Deploying

Maney is meant to run on one small machine that only your own devices can reach, for example over
[Tailscale](https://tailscale.com), with nothing exposed to the public internet.

- **Debian home server**: [deploy/README.md](deploy/README.md) prepares the machine with one script. It then deploys
  every commit on `main` that passes CI and takes nightly backups.
- **Any server with Docker**: create `.env` from `.env.example`, run `docker compose up -d --build` (the app listens
  on `127.0.0.1:8080`), expose it to your private network, for example with `tailscale serve --bg 8080`, register
  your users, then empty `MANEY_REGISTRATION_ALLOWED_EMAILS` and restart to close registration.

Back up the database regularly, for example `docker compose exec db pg_dump -U maney maney | gzip > maney.sql.gz`.

## Project layout

```
backend/    Spring Boot app, one package per feature (user, ledger, importer, bankimport, investments,
            marketdata, reporting, planning, dashboard, illiquidasset, portfolio) plus config, security, common
frontend/   React app: src/api (HTTP client), src/data (queries), src/app (shell, addresses), src/pages, src/features,
            src/charts, src/ui, src/i18n, src/types, src/utils
docs/       Design notes per feature
deploy/     Home-server setup, deploy and backup scripts
scripts/    Developer helpers (Maven in Docker)
docker-compose.yml       Production stack (db + app)
docker-compose.dev.yml   Local development database
```

Loading past movements from any spreadsheet: [docs/historical-csv-import.md](docs/historical-csv-import.md). Moving from
the original one: [docs/sheet-import.md](docs/sheet-import.md).

The design notes in [docs/](docs/) explain each feature's model and decisions. [CLAUDE.md](CLAUDE.md) holds the code
conventions, which also guide the AI agents used on this project.

## Contributing

Bug fixes, documentation and translations are welcome as pull requests. For a new feature, open an issue first.
See [CONTRIBUTING.md](CONTRIBUTING.md) for the setup, the rules the code follows and how reviews work.

## License

Maney is free software under the [GNU Affero General Public License v3.0](LICENSE). You may use, modify and share
it. If you run a modified version as a service for others, you must offer them its source code.

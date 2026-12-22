# Maney: conventions

Personal finance app replacing the owner's Google Sheet. About two users with fully separate data, hosted on
a small VPS and reachable only over Tailscale. Read README.md for running and deploying.

## Build and test

- Backend: `cd backend && ./mvnw verify`, or `scripts/mvn-docker.sh verify` without a local JDK (add `-o` when offline).
  Integration tests use Testcontainers, so Docker must be running.
- Frontend: `cd frontend && npm run lint && npm test && npm run build` (vitest for pure logic such as `utils/format.ts`).
- Production image: `docker build -f backend/Dockerfile .` from the repo root (it builds the frontend too).

## Backend rules

- **Schema changes only through Flyway**: add `backend/src/main/resources/db/migration/V<n>__<what>.sql`.
  Never edit a migration that has already run. Hibernate runs with `ddl-auto=validate`.
- **Business logic and `@Transactional` belong in services** (Spring's
  `org.springframework.transaction.annotation.Transactional`, not jakarta's). Controllers authenticate, validate,
  map and return. Services return DTOs (`spring.jpa.open-in-view=false`), so never hand entities to controllers.
- **Every query is scoped to the logged-in user.** Never load a user-owned entity by id alone. Use
  `findByUserIdAndId`-style repository methods or `AuthenticationHelper`, and treat "not yours" as 404.
- **Money is `BigDecimal`**, never `float`/`double`. Amounts that can be in different currencies carry their currency.
- **Ledger**: every money movement is a `LedgerTransaction` with postings (signed amount per account). Balances are
  never stored: they are sums of postings. Opening balances and corrections are `ADJUSTMENT` transactions
  (`POST /accounts/{id}/balance`). Transfers and adjustments never count as income/expense.
- **Validate every request body** with `@Valid` and Bean Validation constraints (`@Positive`, `@Size(max = 255)`, ...).
  Request DTOs are records; optional fields must be boxed (`Boolean`, not `boolean`): Jackson 3 rejects a missing
  primitive with a 400.
- **Errors**: throw the exceptions in `common/exception` (`NotFoundException` 404, `BadRequestException` 400,
  `ConflictException` 409, `ForbiddenException` 403...). `GlobalExceptionHandler` turns them into RFC 9457 problems.
  Don't add `IllegalArgumentException` as a control path.
- **REST controllers** are prefixed with `/api` automatically (`WebConfig`). Write mappings without it.
- **Settings**: `maney.*` properties are bound in `config/ManeyProperties`. Secrets come only from environment variables.
- **Package layout per feature** (`user`, `ledger`, `importer`, `illiquidasset`, `portfolio`, `marketdata`, `investments`, `reporting`, `bankimport`, `planning`, `dashboard`, `demo`): `controller/`,
  `service/`, `dto/`, `model/` (entities + repositories for now).
- **Tests**: money flows and security rules need an integration test against real Postgres
  (`@SpringBootTest(properties = TestUsers.ALLOW_LIST)` + `@Import(PostgresTestcontainersConfiguration.class)`, calling
  the API through `support/Api`; see `LedgerIntegrationTest`).
  Plain unit tests are for pure logic. Don't add tests that only check a mock returns what it was told to.
- Formatting: Spotless (palantir-java-format). `./mvnw spotless:apply` before committing; `verify` fails otherwise.
- **Market data**: `marketdata` owns instruments (shared per ISIN and written only by the server; users reach them through
  their `user_instrument` link with their own tax rate/treatment, and "not linked" is 404, see `docs/shared-instruments.md`), quotes, daily prices and ECB FX rates; other
  packages read them through `PriceService`. Outbound calls and jobs are off when `maney.market-data.enabled=false`
  (tests). Trades (`investments`) own the BUY/SELL ledger transactions; `/api/transactions` refuses to touch them.
- Javadoc only where it explains something the code doesn't.

## Frontend rules

- All HTTP goes through `src/api/client.ts`: same-origin `/api` paths, CSRF header, errors as `ApiError` (with the
  backend's `code`, see `src/types/errors.ts`). Add one module per resource in `src/api/`.
- UI is Tailwind 4 with the controls in `src/ui/` (built on Base UI) and d3 for the charts, design in
  `docs/frontend.md`. Every user-visible string goes through i18n (`src/i18n/it.json` and `en.json`, same keys).
- Server data is read through the hooks in `src/data/queries.ts` (TanStack Query); call `useChanged()` after any write.
- Pages and their addresses are listed in `src/app/paths.ts`. When an address changes, add the old one to `MOVED` in
  `src/app/App.tsx`. No page under `/assets`: the backend serves Vite's files there.
  Money, numbers and dates are parsed and formatted only through `utils/format.ts` (locale-aware).
- On `ApiError` with status 401, navigate to `/login`.
- Shared types live in `src/types/`.

## Workflow

- Merges on `main` deploy to the home server by themselves (`deploy/README.md`).
- So before opening a PR, run the branch on localhost so the owner can try it:
  - after the checks pass, run `docker compose up -d --build` (http://localhost:8080);
  - open the PR only after their OK;
  - stop the local stack afterwards.

## Team

Role definitions for subagents live in `.claude/agents/` (backend engineer, frontend engineer, code reviewer, QA).

## Roadmap (agreed plan)

- P0 Foundation: done (merged).
- P1 Ledger: transactions + postings, derived balances, tags, categories seeded from the sheet, sheet import: done (merged).
- P2 Frontend: Mantine, i18n (Italian/English), PWA, quick-add (branch `feature/phase-2-frontend`; design in `docs/phase-2-frontend.md`); first deploy needs the owner's VPS.
- P3 Investments: instruments, buy/sell, holdings, price provider (Yahoo, swappable) every minute, ECB FX rates
  (branch `feature/phase-3-investments`; design in `docs/phase-3-investments.md`).
- P4 Reporting: net worth, monthly history since 2024 (with the sheet's figures for comparison), cash flow, charts,
  gain/loss gross/net of tax, Modified Dietz/TWR/XIRR, price and "Storico Patrimonio" imports
  (branch `feature/phase-4-reporting`; design in `docs/phase-4-reporting.md`).
- P5 Bank CSV import with per-row review: Revolut preset and saved column mappings, duplicate detection,
  category rules learned from the review (branch `feature/phase-5-bank-import`; design in `docs/phase-5-bank-import.md`).
- P6 Recurring transactions (due list, auto-post), budgets with rollover, allocation goals with contribution advice
  (branch `feature/phase-6-planning`; design in `docs/phase-6-planning.md`).
- P7 Analysis: breakdowns by country/region/sector/currency from the ETF weights the user types, value-over-time chart
  and gain breakdown (branch `feature/phase-7-analysis`; design in `docs/phase-7-analysis.md`).

# Maney: conventions

Personal finance app replacing the owner's Google Sheet. About two users with fully separate data, hosted on
a small VPS and reachable only over Tailscale. Read README.md for running and deploying.

## Build and test

- Backend: `cd backend && ./mvnw verify`. Integration tests use Testcontainers, so Docker must be running.
- Frontend: `cd frontend && npm run lint && npm run build`.
- Production image: `docker build -f backend/Dockerfile .` from the repo root (it builds the frontend too).

## Backend rules

- **Schema changes only through Flyway**: add `backend/src/main/resources/db/migration/V<n>__<what>.sql`.
  Never edit a migration that has already run. Hibernate runs with `ddl-auto=validate`.
- **Business logic and `@Transactional` belong in services** (Spring's
  `org.springframework.transaction.annotation.Transactional`, not jakarta's). Controllers authenticate, validate,
  map and return. Some older controllers (cash movements, transfers) still hold logic; Phase 1 moves it.
- **Every query is scoped to the logged-in user.** Never load a user-owned entity by id alone. Use
  `findByUserIdAndId`-style repository methods or `AuthenticationHelper`, and treat "not yours" as 404.
- **Money is `BigDecimal`**, never `float`/`double`. Amounts that can be in different currencies carry their currency.
- **Validate every request body** with `@Valid` and Bean Validation constraints (`@Positive`, `@Size(max = 255)`, ...).
- **Errors**: throw the exceptions in `common/exception` (`NotFoundException` 404, `BadRequestException` 400,
  `ConflictException` 409, `ForbiddenException` 403...). `GlobalExceptionHandler` turns them into RFC 9457 problems.
  Don't add `IllegalArgumentException` as a control path.
- **REST controllers** are prefixed with `/api` automatically (`WebConfig`). Write mappings without it.
- **Settings**: `maney.*` properties are bound in `config/ManeyProperties`. Secrets come only from environment variables.
- **Package layout per feature**: `controller/`, `service/`, `dto/`, `model/` (entities + repositories for now).
- **Tests**: money flows and security rules need an integration test against real Postgres
  (`@SpringBootTest` + `@Import(PostgresTestcontainersConfiguration.class)`; see `SecurityIntegrationTest`).
  Plain unit tests are for pure logic. Don't add tests that only check a mock returns what it was told to.
- Javadoc only where it explains something the code doesn't.

## Frontend rules

- All HTTP goes through `src/api/client.ts`: same-origin `/api` paths, CSRF header, errors as `ApiError`.
  Add one module per resource in `src/api/`.
- On `ApiError` with status 401, navigate to `/login`.
- Shared types live in `src/types/`.

## Roadmap (agreed plan)

- P0 Foundation: done on branch `refactor/phase-0-foundation`.
- P1 Ledger: transactions + postings, derived balances, tags, categories seeded from the sheet, sheet import.
- P2 Frontend: Mantine, i18n (Italian/English), PWA, quick-add; first deploy.
- P3 Investments: instruments, buy/sell, holdings, price provider (Yahoo, swappable) every minute, ECB FX rates.
- P4 Reporting: net worth, monthly snapshots since 2024, charts, gain/loss gross/net of tax, TWR/XIRR.
- P5 Bank CSV import with per-row review. P6 Recurring transactions, budgets, allocation goals.

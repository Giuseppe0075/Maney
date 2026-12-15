# Contributing to Maney

Thanks for your interest in Maney. It is a small, self-hosted personal finance app maintained by one person, so this
guide aims to keep contributions easy to send and easy to review.

## What to send

| Kind of change                                   | How                                                      |
|--------------------------------------------------|----------------------------------------------------------|
| Bug fix, documentation, translation, test        | Open a pull request directly.                            |
| New feature, new data source, behaviour change   | Open an issue first and wait for agreement before coding. |
| Security problem                                 | Don't open a public issue: see [Security](#security).    |

Features need an issue because the roadmap and the scope (a few users, free data sources, no public internet
exposure) are decided by the maintainer. A short issue saves you from writing code that can't be merged.

When you report a bug, include what you did, what you expected, what happened, and the browser or the server logs if
relevant. **Never paste real financial data**: no bank statements, IBANs, account numbers, real names or merchants.
Use invented values.

## Setting up

Follow [Getting started](README.md#getting-started) in the README. In short: Docker, Node 24 and Java 25 (or
`scripts/mvn-docker.sh` instead of a local JDK), the development database from `docker-compose.dev.yml`, the backend
with `./mvnw spring-boot:run` and the frontend with `npm run dev`. Register with `dev@maney.local`.

Set `MANEY_MARKET_DATA_ENABLED=false` while developing unless your change is about market data: it keeps your
machine from calling the price sites.

## Before you open a pull request

Run all the checks. CI runs the same ones on every pull request.

```bash
cd backend && ./mvnw spotless:apply && ./mvnw verify
cd frontend && npm run lint && npm test && npm run build
```

- Keep a pull request to one change. Split unrelated fixes.
- Work on a branch in your fork (`fix/...`, `feature/...`, `docs/...`), based on the latest `main`.
- Write commit messages that say what changed and why, in the imperative ("Fix rounding of fund taxes").
- In the description, say what you changed, how you tested it, and link the issue for a feature.
- Add screenshots for visible UI changes, in both light and dark mode if colours changed.

## How the code is organized

The full conventions are in [CLAUDE.md](CLAUDE.md). The design notes for each feature are in [docs/](docs/). These
are the rules a review checks first.

### Backend (Spring Boot)

- **Packages per feature** (`ledger`, `investments`, `marketdata`, `reporting`, ...), each with `controller/`,
  `service/`, `dto/` and `model/`.
- **Controllers are thin**: they authenticate, validate, map and return. Business logic and `@Transactional`
  (Spring's) belong in services, and services return DTOs, never entities.
- **Every query is scoped to the logged-in user.** Never load a user's data by id alone; something that isn't yours
  is a 404. Instruments and prices are shared, but users reach them only through their own link.
- **Money is `BigDecimal`**, never `float` or `double`. An amount that can be in several currencies carries its
  currency.
- **The ledger**: every money movement is a transaction with postings, and balances are never stored. Opening
  balances and corrections are adjustments.
- **Schema changes go through a new Flyway migration** (`V<n>__<what>.sql`). Never edit a migration that is already
  on `main`.
- **Validate every request body** with Bean Validation. Request DTOs are records, and optional fields are boxed
  types.
- **Errors** are the exceptions in `common/exception`, which become RFC 9457 problems with a machine-readable `code`.
- **Formatting** is Spotless with palantir-java-format. `./mvnw spotless:apply` fixes it; `verify` fails without it.

### Frontend (React)

- All HTTP goes through `src/api/client.ts`, one module per resource.
- The UI uses Mantine components.
- **Every visible string goes through i18n**: add each key to both `src/i18n/it.json` and `src/i18n/en.json`. If you
  only speak one of the two languages, say so in the pull request and the maintainer will fill in the other.
- Money, numbers and dates are parsed and formatted only through `src/utils/format.ts`.
- Shared types live in `src/types/`.

## Tests

- **Money flows and security rules need an integration test** against a real Postgres: the backend tests use
  Testcontainers (`@SpringBootTest` with `PostgresTestcontainersConfiguration`) and call the API through
  `support/Api`. See `LedgerIntegrationTest` for an example.
- Pure logic gets plain unit tests: JUnit in the backend, Vitest in the frontend (for example `utils/format.ts`).
- Don't add tests that only check that a mock returns what it was told to.
- Tests never call external services. Market data is off in tests, and providers are replaced by fakes.
- Fixtures use invented people, accounts and merchants. Public market data, such as a trimmed justETF page, is fine.

## External services

Maney uses free public sources for prices, exchange rates and fund data (see [Market data](README.md#market-data)).
Changes must keep requests polite: the existing spacing between requests, no new scraping targets without an issue,
and no paid or key-based APIs as a requirement. Secrets come only from environment variables and are never
committed.

## Review and merging

- The maintainer reviews every pull request. Expect questions or requested changes: they are part of the process,
  not a rejection.
- A pull request is merged only when CI passes and the change has been tried on a local stack.
- `main` is deployed automatically to the maintainer's own server, so changes to `deploy/`, `.github/`,
  authentication or migrations get an especially careful review.

## Security

Please report vulnerabilities privately through GitHub: **Security → Report a vulnerability** on the repository. Don't
open a public issue for them. Include the steps to reproduce and the impact you see.

## License

Maney is licensed under the [GNU AGPL v3.0](LICENSE). By contributing, you agree that your contribution is licensed
under the same terms.

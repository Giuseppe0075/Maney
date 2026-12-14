# Phase 2: frontend (design)

Goal: make Maney pleasant to use every day on the phone and the laptop, so the Google Form and the sheet can go.
- A real UI kit.
- Italian and English.
- An installable app (PWA).
- A quick-add that takes a few seconds.
- Screens for everything the API already does: transactions, categories, tags, accounts and balances.

This phase changes the frontend only. The API from Phases 1 and 3 is already there, and its shapes are in the
controllers and DTOs, `docs/phase-3-investments.md`, and `src/types/`. If a screen needs an endpoint that doesn't
exist, write it down in "Backend gaps" below instead of working around it.

## Stack

- **Mantine** (current major: `@mantine/core`, `@mantine/hooks`, `@mantine/dates`, `@mantine/notifications`,
  `@mantine/form`), with `@tabler/icons-react`.
  - The light/dark scheme follows the system, with a toggle in the header. It replaces `context/ThemeContext`.
  - Remove the hand-written CSS files once nothing uses them.
- **i18n:** `i18next` + `react-i18next`.
  - Locale files `src/i18n/it.json` and `src/i18n/en.json`. Italian is the default; the choice is saved in
    `localStorage` and switchable from the header.
  - Every user-visible string goes through `t()`.
  - Numbers, money and dates are formatted with `Intl` for the active language (`it-IT` / `en-GB`). Money is always
    EUR unless an account or quote says otherwise. Keep `utils/format.ts` as the one place for this.
  - Category names come from the user's data and are not translated.
- **PWA:** `vite-plugin-pwa`.
  - A manifest with name "Maney", icons (192, 512, maskable, apple-touch) and theme colour.
  - Auto-update with a "new version available" notification.
  - Precache the app shell only, and never cache `/api/*` (the data must always be live). Offline, show a clear
    "you are offline" state.
  - Works when added to the iPhone home screen, safe areas included.
- **Routing:** keep react-router. Use an `AppShell` with a navbar on desktop and a bottom tab bar on mobile:
  Dashboard (the Investments page until Phase 4 adds the dashboard), Movimenti, Investimenti, Conti, Altro (import,
  instruments, categories and tags, other assets, settings).
  - Unauthenticated routes: login and register.
  - A 401 anywhere → `/login` (existing rule).

## Screens

1. **Quick-add** (the most important one): a big "+" button, floating on mobile and in the header on desktop, opens a
   modal (a full-screen sheet on mobile).
   - Type (expense, the default / income / transfer).
   - Amount: autofocused, numeric keypad on mobile, comma or point accepted.
   - Category: a grid of the user's categories with emojis, then subcategories. The most used categories come first,
     based on the last 90 days of transactions.
   - Account: defaults to the last one used, remembered in `localStorage`. A transfer picks from/to.
   - Date (today by default, quick chips for "ieri"), note and tags (autocomplete from `/api/tags`).
   - Saving shows a toast with "Annulla" (delete the transaction just created) and keeps the modal open for another
     entry if the user ticks "aggiungi un altro".
   - Keyboard: Enter saves, Esc closes.
   - The whole flow should take under 10 seconds for a typical expense.
2. **Movimenti:** a transaction list grouped by day, with infinite scroll or pages over `GET /api/transactions`.
   - Filters: period, account, category, tag, kind, text.
   - Each row shows the category emoji and name, note, account, signed amount (coloured) and tags.
   - Tap to edit in the same form as quick-add; delete with confirmation.
   - BUY/SELL rows are read-only, with a link to the Investments page, since the API refuses to edit them.
3. **Conti:** accounts with their balances and totals per type.
   - Create, edit, archive.
   - "Imposta saldo" (`POST /accounts/{id}/balance` with a date) explains that Maney adds an adjustment for the
     difference.
4. **Categorie e tag:** the category tree (parent → subcategories) with emoji picker, rename, move under another
   parent, delete. A 409 when in use is shown clearly. Tags: rename, delete.
5. **Existing pages:** move Investments, Instruments, Import, Accounts, Portfolio / other assets, Login and Register
   to Mantine and i18n, keeping their behaviour, including 60 s visible-tab polling and the 15-minute delay note.
6. **Impostazioni:** language, theme, logout, the logged-in email.

## Quality bar

- `npm run lint && npm run build` with no warnings.
- Usable at 375 px wide and on desktop.
- Every page has loading, empty and error states.
- Forms show the API's RFC 9457 field errors next to the fields.
- No new HTTP outside `src/api/` (`client.ts` rules).
- Accessible: labels on inputs, focus visible, colour is never the only signal.

## Backend gaps

Write here anything a screen needs that the API doesn't offer yet. The tech lead decides.

Found while building Phase 2. Still open (the frontend degrades gracefully for each one):

1. **No way to empty a category before deleting it.** Delete returns 409 (`CATEGORY_IN_USE`) while transactions use
   the category, so the user has to re-categorise them one by one. A "move all transactions to category X" (or a
   `replacementId` on delete) would close that loop. **Deferred to Phase 6.**
2. **Totals per period.** Movimenti shows a daily net computed from the rows that are loaded (pages of 50). Period
   totals (income, expense, net for the current filter) need a summary endpoint. **Deferred to Phase 4** (reporting).

### Resolved

1. **Machine-readable error codes.** Problems carry an optional `code` property, a stable UPPER_SNAKE string from
   `common/exception/ErrorCode`, next to the English `detail`. The frontend should switch on `code` (exposed as
   `ApiError.code`) and fall back to `detail` when it is absent. Codes are part of the API: new ones may be added,
   existing ones are never renamed. Problems without a code (for example an unknown currency) keep
   only `detail`.
2. **Generated notes.** `POST /accounts/{id}/balance` stores the adjustment with no note; Movimenti labels ADJUSTMENT
   rows with the translated kind ("Rettifica"). Rows written by older versions still have the English note
   "Balance set to …": no migration clears them (any migration on this branch would be numbered above the V5 of a
   later phase and break Flyway validation once that lands). Instead the frontend hides an adjustment note that
   matches `^Balance set to ` (`visibleNote` in `src/types/ledger.ts`), in the list and in the edit form, so saving
   such a row drops it.
3. **Category usage.** `GET /api/categories/usage?days=90` returns `[{categoryId, count, lastUsedOn}]` for the
   user's counted transactions dated from `days` days ago to today (Europe/Rome), `days` 1 to 366 (default 90,
   anything else is a 400). Sorted by count, then most recent use, then id. Each row counts the category itself: a
   subcategory's uses are not added to its parent (the quick-add adds them when it ranks the top-level grid).
   Unused categories are not listed. Quick-add (`QuickAddProvider`) uses it instead of ranking the newest 200
   transactions.
4. **Trade id on transactions.** `TransactionResponse.tradeId` is the owning trade of a BUY/SELL transaction, null
   otherwise. The list loads the ids of a page's trade rows in one extra query (none when the page has no trade
   rows). BUY/SELL rows in Movimenti link to `/investments?trade=<id>`; the Investments page does not highlight the
   trade yet.
5. **`manifest.webmanifest`** is served as `application/manifest+json` (a servlet-container MIME mapping in
   `WebConfig`).

### Error codes

| Code | Status | When |
|---|---|---|
| `VALIDATION` | 400 | Bean Validation failed on the request body; `fieldErrors` says which fields. |
| `DATA_CONFLICT` | 409 | A database constraint failed (a race the service checks did not catch). |
| `DUPLICATE_NAME` | 409 | Another account, tag, bank mapping, or category under the same parent already has this name (case-insensitive). |
| `DUPLICATE_EMAIL` | 409 | Registration with an email already in use. |
| `DUPLICATE_ISIN` | 409 | An instrument with this ISIN already exists. |
| `REGISTRATION_CLOSED` | 403 | Registration with an email that is not on the allow-list. |
| `ACCOUNT_IN_USE` | 409 | Deleting an account that has transactions (archive it instead). |
| `ACCOUNT_CURRENCY_LOCKED` | 409 | Changing the currency of an account that has transactions. |
| `IBAN_IN_USE` | 409 | Account create/update with an IBAN another account of the user already has. Property `accountId` (that account). A malformed IBAN is a 400 `VALIDATION` with `fieldErrors.iban`. |
| `CATEGORY_IN_USE` | 409 | Deleting a category that transactions use. |
| `CATEGORY_HAS_SUBCATEGORIES` | 409 / 400 | Deleting a category with subcategories (409), or moving one under a parent (400). |
| `TRADE_TRANSACTION` | 409 | `PUT`/`DELETE /api/transactions/{id}` on a BUY/SELL transaction: change it from the trades. |
| `TRADE_KIND` | 400 | `POST`/`PUT /api/transactions` with kind BUY or SELL. |
| `OVERSELL` | 400 / 409 | A trade create or edit (400), or a trade delete (409), would leave a sell larger than the quantity held at its date. |
| `FUTURE_TRADE` | 400 | A trade dated after today. |
| `TRADE_CURRENCY` | 400 | A trade (or imported trade) on a non-EUR account. |
| `TAXES_ON_BUY` | 400 | Taxes on a buy (they are only withheld on sells). |
| `COSTS_EXCEED_AMOUNT` | 400 | Fees and taxes of a sell exceed its amount. |
| `EXPOSURE_KEY` | 400 | An exposure weight names an unknown or repeated country/sector (`dimension`, `index`, `key`). |
| `EXPOSURE_TOTAL` | 400 | An instrument's country or sector weights add up to more than 100 (`dimension`, `total`). |
| `EXPOSURE_SOURCE_URL` | 400 | `PUT /api/instruments/{id}/exposure-source` with a link that is not an English iShares (`www.ishares.com/…/en/products/{id}/{slug}`), Vanguard UK ETF page, English Invesco ETF page (`www.invesco.com/{site}/en/financial-products/etfs/{slug}.html`), or justETF ETF profile (`www.justetf.com/{lang}/etf-profile.html?isin={ISIN}`). |
| `EXPOSURE_ISIN_MISMATCH` | 400 | The linked page is about another fund (`pageIsin`); nothing is saved. |
| `EXPOSURE_FETCH` | 503 | Reading the fund page failed (blocked, gone, no data, a label Maney cannot map, a dimension that came back empty...); `detail` says why. On link nothing is saved; on refresh the weights stay and the error is recorded. |
| `EXPOSURE_LINKED` | 409 | `PUT /api/instruments/{id}/exposure` with a list the linked fund page publishes (unlink it first; lists it doesn't publish can be typed). |
| `INSTRUMENT_IN_USE` | 409 | Deleting an instrument that trades use. |
| `CSV_UNREADABLE` | 400 | Bank import: the uploaded body could not be read. |
| `CSV_INVALID` | 400 | Bank import: the file is not a valid CSV (e.g. an unclosed quote). |
| `CSV_EMPTY` | 400 | Bank import: the file is empty. |
| `CSV_TOO_LARGE` | 400 | Bank import: over 5 MB. Property `maxBytes`. |
| `CSV_TOO_MANY_ROWS` | 400 | Bank import: over 20,000 data rows. Property `maxRows`. |
| `CSV_NO_HEADER_ROW` | 400 | Bank import: the file has fewer lines than the mapping's header row. Property `headerRow`. |
| `MAPPING_COLUMN_MISSING` | 400 | Bank import: columns the mapping names are not in the file's header. Property `columns` (names as in the mapping). |
| `MAPPING_INVALID_DATE_PATTERN` | 400 | Bank mapping save or upload: the date format is not a valid pattern, or does not read a full date. |
| `MAPPING_AMOUNT_COLUMNS` | 400 | Bank mapping save or upload: map either the amount column or the debit/credit columns. |
| `MAPPING_OR_PRESET_REQUIRED` | 400 | Bank import upload without exactly one of `mappingId` / `preset`. |
| `GENERIC_NEEDS_MAPPING` | 400 | Bank import upload with `preset=GENERIC`: save a mapping and upload with its `mappingId`. |
| `IMPORT_NOT_OPEN` | 409 | PATCH, commit, suggest or DELETE of a committed or discarded import. Property `importStatus` (`COMMITTED`/`DISCARDED`). |
| `IMPORT_PENDING_ROWS` | 409 | Commit with rows still `PENDING`. Property `rowNumbers` (all of them; `detail` lists at most 30). |
| `IMPORT_ROWS_ALREADY_IMPORTED` | 409 | Commit with accepted rows whose import key reached the ledger since the upload. Property `rowNumbers`. |
| `TRANSFER_ALREADY_BOOKED` | 409 | Commit with accepted transfers whose other side is now in the ledger; those rows are saved as `DUPLICATE` (not rolled back). Property `rowNumbers`. |
| `ROW_KIND_NOT_ALLOWED` | 400 | Bank import review: a row's kind is not EXPENSE, INCOME or TRANSFER. Property `rowNumber`. |
| `ROW_KIND_SIGN` | 400 | Bank import review: money out marked INCOME, or money in marked EXPENSE. Property `rowNumber`. |
| `ROW_INVALID` | 400 | Bank import review or commit: an accepted row is not a valid transaction (in practice a transfer with no other account, the same account, or one in another currency). Property `rowNumber`. |
| `ROW_REMEMBER_NEEDS_CATEGORY` | 400 | Bank import review: `remember` on a row that is not an expense or income with a category. Property `rowNumber`. |
| `ROW_REMEMBER_NO_MERCHANT` | 400 | Bank import review: `remember` on a row whose text has no merchant name. Property `rowNumber`. |
| `REMEMBER_LIMIT` | 400 | Bank import review: more than 200 items with `remember` in one batch. Property `maxRemembered`. |
| `RULE_INVALID_REGEX` | 400 | Category rule: the REGEX pattern does not compile. |
| `RULE_BACKREFERENCE` | 400 | Category rule: the REGEX pattern uses back-references (`\1`, `\k<name>`). |
| `RULE_INVALID_KIND` | 400 | Category rule with kind TRANSFER (only EXPENSE, INCOME or none). |
| `RULE_DUPLICATE` | 409 | Category rule: the same match, pattern (case-insensitive) and kind already exist. |
| `ASSISTANT_NOT_CONFIGURED` | 409 | `POST /api/bank-imports/{id}/suggest` without a Jev key on the server (`MANEY_JEV_API_KEY`, an OpenRouter key); see docs/jev-suggestions.md. |
| `SUGGESTION_RUNNING` | 409 | `POST /api/bank-imports/{id}/suggest` while another call for the same import is under way (another tab, a repeated click). |
| `STATEMENT_FORMAT_UNKNOWN` | 400 | Bank import upload with automatic detection (no `preset`/`mappingId`, or `preset=AUTO`): no built-in format recognises the file; choose a saved column mapping (docs/statement-adapters.md). |
| `STATEMENT_FORMAT_MISMATCH` | 400 | Bank import upload with an explicit `preset` that does not recognise the file. Properties `format` (the one chosen) and, when another built-in format recognises it, `detectedFormat`. |
| `STATEMENT_NO_ACCOUNT_SECTION` | 400 | Bank import of a Revolut report that has no current account in the account's currency. Property `currencies` (those the report has). |
| `RECURRING_KIND` | 400 | A recurring template whose kind is not EXPENSE, INCOME or TRANSFER. |
| `RECURRING_TO_ACCOUNT` | 400 | `toAccountId` on a recurring expense or income. |
| `RECURRING_END_BEFORE_START` | 400 | A recurring template's `endOn` is before its `startOn`. |
| `SCHEDULE_INCOMPLETE` | 400 | The schedule type misses a field it needs (e.g. MONTHLY without `dayOfMonth`). |
| `SCHEDULE_INVALID_DAY` | 400 | A YEARLY schedule on a day its month never has (e.g. 30 February). |
| `RECURRING_PAUSED` | 409 | Confirm or skip on a paused template. |
| `OCCURRENCE_SKIPPED` | 409 | Confirming an occurrence that was skipped. |
| `OCCURRENCE_RECORDED` | 409 | Skipping an occurrence that was already recorded (delete its transaction instead). |
| `OCCURRENCE_PAUSED` | 409 | Confirming an occurrence that fell while the template was paused. |
| `OCCURRENCE_NOT_DUE` | 409 | Confirm or skip on an occurrence before the template's next due date that was never handled, or after it ended (a date off the schedule is 404). |
| `BUDGET_OVERLAP` | 409 | Another budget of the same category (or another total budget) covers some of the months. |
| `BUDGET_SUBCATEGORY` | 400 | A budget on a subcategory (budgets go on top-level categories). |
| `BUDGET_MONTHS` | 400 | A budget's `toMonth` is before its `fromMonth`. |
| `INVALID_MONTH` | 400 | A budget month (field or `?month=`) that is not `yyyy-MM`. |
| `TARGETS_SUM` | 400 | Allocation targets that do not sum to 100 (± 0.01). |
| `TARGETS_MIXED_LEVELS` | 400 | Allocation targets mixing asset classes and instruments. |
| `TARGETS_UNKNOWN_KEY` | 400 | A target key that is neither an asset class nor `instrument:<id>`. |
| `TARGETS_DUPLICATE` | 400 | The same allocation target twice. |
| `UNKNOWN_INSTRUMENT` | 400 | An allocation target naming an instrument that is not in the catalog. |
| `CONTRIBUTION_AMOUNT` | 400 | `GET /api/allocation?amount=` not positive or with more than 2 decimals. |

## Decisions taken while building it

- **Routes** are English and flat: `/` (Dashboard), `/transactions`, `/investments`, `/accounts`, `/more`,
  `/categories`, `/import`, `/instruments`, `/other-assets`, `/other-assets/:id`, `/settings`. The old `/user/*` paths redirect.
  Not `/assets`: the backend serves the hashed build files there, so a reload of that path would never reach the SPA.
- **Dashboard** is the holdings overview (positions and totals, polled every 60 s); Investimenti is the same plus the
  trade list and the "new trade" form. Phase 4 replaces the dashboard.
- **Updates prompt instead of reloading on their own** (`registerType: 'prompt'`): a silent reload could lose a
  half-typed quick-add. The "new version" notification stays until the user presses "Aggiorna"; the app also checks
  for a new version every hour while open.
- **Reference data** (accounts, categories, tags) is loaded once by the app layout and shared through a context;
  screens that change it call `changed()`, which also refreshes balances and the quick-add ranking.
- **Amounts** are typed in a text field and parsed by `parseDecimal(text, locale, maxDecimals)` in
  `utils/format.ts` (unit tests in `format.test.ts`, `npm test`). With both separators the last one is decimal
  (`1.234,56`). A lone separator is thousands only if it is the language's grouping one, followed by exactly 3 digits,
  with no leading 0 (`1.000` is 1000 in Italian, `1,000` in English); otherwise it is decimal (`12,50`, `12.5`,
  `0.125`). Decimals are counted on the text (money 2, quantities 8, tax-rate percentages 2), so ambiguous input is an
  error instead of an amount off by 1000. Money shows the thousands separator in both languages.
- **API problems** with a known `code` are shown with a translated message (`errors.codes.*`, through `useFormError`);
  forms put them on the field they concern. Unknown codes and problems without one show the English `detail`.
- **The emoji picker** is a small built-in grid plus a free text field, not a dependency.
- **Icons** are committed PNGs drawn by `frontend/scripts/generate-icons.mjs` (no dependencies, no network). Run
  `node scripts/generate-icons.mjs` from `frontend/` to redraw them after changing the colour or the glyph.
- **The colour-scheme bootstrap** lives in `public/color-scheme.js`, not inline in `index.html`, because the
  backend's Content-Security-Policy (`default-src 'self'`) blocks inline scripts.

## First deploy

Needs the owner's VPS and Tailscale, so it isn't part of the build. The README's deploy section stays the guide.
Check that the production image (`docker build -f backend/Dockerfile .`) builds with the new frontend.

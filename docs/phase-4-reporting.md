# Phase 4: reporting (design and contract)

Goal: replace the sheet's reporting tabs:
- **Storico Patrimonio:** month-end net worth since 01/2024, with liquidity, value per instrument, investments,
  invested amount, gains and total.
- **Patrimonio:** per-instrument P/L for today, the week, the month and the year so far, gross and net.
- **E/U:** a pivot of income and expenses per month, category and subcategory.
- **Dati e Calcoli:** asset allocation, total liquidity, top income and expense categories for a year.

The phase also adds returns (TWR, XIRR) and the manual import of price history that the owner chose over a paid API.

This document is the contract between the backend packages and the frontend. Change it, and tell the tech lead,
before changing a shape described here.

## Packages and ownership

| Package | Owns | Depends on |
|---|---|---|
| `reporting` (new) | Net worth now and month by month, cash-flow pivot, performance (period P/L, TWR, XIRR) | `ledger`, `investments`, `marketdata`, `illiquidasset` (reads only) |
| `importer` | Price-history CSV import, "Storico Patrimonio" import | `marketdata`, `reporting.model`, `investments` (reads) |
| `marketdata` | `PriceSource` on daily closes, and provider upserts that respect it | |

Nothing here creates ledger transactions. Every report is computed on request from postings, trades and prices; no
balance or value is stored. The only stored figures are the sheet's own month-end numbers, kept so they can be
compared with Maney's.

## Data model (`V5__reporting.sql`, already on the branch)

- `instrument_price_daily.source`: `PROVIDER` (default), `MANUAL` or `SHEET` (Java enum `PriceSource`).
  - The live provider's upserts must not overwrite a `MANUAL` or `SHEET` row. Its `on conflict` update applies only
    `where instrument_price_daily.source = 'PROVIDER'`.
  - Imports may overwrite `PROVIDER` rows of past days. They never touch today's row (Europe/Rome), which follows
    the live quote.
- `net_worth_reference(user_id, month, liquidity, investments, invested, total)`: the sheet's month-end figures in
  EUR. `month` is the first day of the month. One row per user and month; re-importing replaces the row. Entity and
  repository: `reporting.model.NetWorthReference` / `NetWorthReferenceRepository`.

## Valuation rules (shared by every report)

**Value of the user's assets at the end of day D**, in EUR:
- **Account balance:** the sum of the account's postings with `occurred_on <= D`. A non-EUR account is converted at
  the ECB rate on or before D (`PriceService.toEur`). Archived accounts count too, since history must not change when
  an account is archived.
- **Position:** the instrument's trades with date ≤ D, through `PositionCalculator`, which gives quantity and cost
  basis.
- **Price at D:**
  - For D = today: the latest quote, exactly as `/holdings` values it.
  - For a past D:
    1. The newest `instrument_price_daily` close with `price_date <= D`, at most 31 days old, converted to EUR at the
       rate on or before that close's date.
    2. Otherwise, the unit price of the user's newest trade of that instrument on or before D. Trade amounts are in
       EUR, since trades use EUR accounts only. The instrument is then listed as `estimated` for that date.
    3. Otherwise, there is no value for that position on that date.
- **Other assets** (`illiquid_asset`): today's estimated value, converted to EUR. They have no date, so they count in
  the current net worth only, not in the history (documented in the UI).
- **Liquidity** = all account balances, broker cash accounts included. **Investments** = the positions' market value.
  **Invested** = the cost basis of the open positions. **Gains** = investments − invested, which is unrealized and
  matches the sheet's "Gains" column. **Total** = liquidity + investments (+ other assets, for the current figure only).

Amounts in responses are rounded to 2 decimals (HALF_EVEN, as in Phase 3); percentages are fractions with 4 decimals
(0.1234 = 12.34%).

## API (all under `/api`, scoped to the logged-in user, 401 without a session)

### `GET /reports/net-worth`
Current net worth (the dashboard). It calls `HoldingsService`, so it triggers the same on-demand price refresh as
`/holdings` and returns its `refreshing` flag and `lastQuoteAt`.
```json
{
  "date": "2026-12-11", "currency": "EUR", "lastQuoteAt": "...", "refreshing": false,
  "total": 0.00, "totalNetOfTax": 0.00,
  "liquidity": { "total": 0.00, "accounts": [ { "accountId": 1, "name": "", "type": "CHECKING", "currency": "EUR", "balance": 0.00, "balanceEur": 0.00 } ] },
  "investments": { "marketValue": 0.00, "costBasis": 0.00, "unrealizedGain": 0.00, "estimatedTax": 0.00, "missingPrices": 0 },
  "otherAssets": { "total": 0.00, "items": [ { "id": 1, "name": "", "value": 0.00 } ] },
  "allocation": [ { "key": "LIQUIDITY", "value": 0.00, "pct": 0.0000 } ]
}
```
- `totalNetOfTax` = total − investments.estimatedTax.
- `allocation` keys: `LIQUIDITY`, the asset classes (`EQUITY`, `BOND`, `COMMODITY`, `MONEY_MARKET`, `OTHER`) and
  `OTHER_ASSETS`. Only non-zero entries, sorted by value descending; pct is relative to total.
- Archived accounts with a zero balance are omitted from `accounts`.
- Positions without a value are left out of the totals and counted in `missingPrices`.

### `GET /reports/net-worth/history?from=2024-01&to=2026-12`
One entry per month, valued at the end of the month (for the current month, today, with `partial: true`).
- Default `from`: the month of the user's first posting or trade.
- Default `to`: the current month.
- `from` > `to`, a month in the future, or more than 240 months → 400.
- No data at all → `months: []`.
- `accountsFrom`: the first month that ends with money in an account, or `null`. Trades imported without an account can go
  further back; until this month the liquidity is unknown, not zero.
- `earlier` (default range only): the sheet's figures for the months before `accountsFrom`, oldest first, as
  `{ month, liquidity, investments, invested, total }`. Maney computes nothing for them.
```json
{ "currency": "EUR", "accountsFrom": "2024-01", "earlier": [], "months": [ {
    "month": "2024-01", "date": "2024-01-31", "partial": false,
    "liquidity": 0.00, "investments": 0.00, "invested": 0.00, "gains": 0.00, "total": 0.00,
    "instruments": [ { "instrumentId": 1, "name": "", "quantity": 0.0, "value": 0.00, "estimated": false } ],
    "reference": { "liquidity": 0.00, "investments": 0.00, "invested": 0.00, "total": 0.00 }
} ] }
```
- `instruments` lists the positions open at that date. A position without a value has `value: null` and is not
  summed.
- `reference` holds the sheet's figures for that month, or `null` when none were imported.
- The month's last day counts even when it is a weekend: the price rule picks the last close on or before it.

### `GET /reports/cash-flow?from=2026-01&to=2026-12`
The E/U pivot, built from counted transactions only (`counted = true`: income and expenses; never transfers,
adjustments or trades). Months run from `from` to `to`, at most 120; the defaults are January of the current year to
the current month. Amounts are signed (income positive, expenses negative) and converted to EUR at the rate on or
before the transaction date.
```json
{ "currency": "EUR", "months": ["2026-01"],
  "totals": { "income": [0.00], "expense": [0.00], "net": [0.00], "savingsRate": [0.0000],
              "incomeTotal": 0.00, "expenseTotal": 0.00, "netTotal": 0.00, "savingsRateTotal": 0.0000 },
  "categories": [ { "kind": "EXPENSE", "categoryId": 1, "name": "Spesa", "emoji": "🛒", "amounts": [0.00], "total": 0.00,
                    "subcategories": [ { "categoryId": 7, "name": "Supermercato", "emoji": null, "amounts": [0.00], "total": 0.00 } ] } ] }
```
- Every `amounts` array aligns with `months`.
- Income and expenses are never offset. A category with both has two rows, one with `kind` `INCOME` (amounts ≥ 0) and
  one with `EXPENSE` (≤ 0), each with its own subcategories.
- A transaction on a subcategory counts in its parent's row and in the subcategory row. A transaction on the parent
  itself shows as a subcategory named `null` ("other"), only when such transactions exist.
- Transactions without a category are grouped under `categoryId: null`.
- Categories with no movement in the range are omitted. They are sorted by `total` ascending, so the biggest expenses
  come first.
- `income`/`expense` are the sums of the income/expense rows per month. "Investimenti" income (interest,
  dividends) is income like any other category.
- `savingsRate` = net / income, or `null` when income is 0.

### `GET /reports/performance`
Investment performance, for the dashboard and the Investments page. It triggers the on-demand refresh like
`/holdings`.
```json
{ "asOf": "2026-12-11", "currency": "EUR", "refreshing": false,
  "total": { "periods": { "1D": {...}, "1W": {...}, "1M": {...}, "YTD": {...}, "1Y": {...}, "ALL": {...} },
             "grossGain": 0.00, "netGain": 0.00, "realizedGain": 0.00, "realizedTaxes": 0.00, "estimatedTax": 0.00,
             "fees": 0.00, "offsettableLosses": 0.00, "lossTaxCredit": 0.00 },
  "instruments": [ { "instrumentId": 1, "name": "", "isin": "", "open": true, "periods": { ... },
                     "grossGain": 0.00, "netGain": 0.00, "realizedGain": 0.00, "realizedTaxes": 0.00, "estimatedTax": 0.00 } ] }
```
**Period entry:**
`{ "from": "2026-12-04", "startValue": 0.00, "endValue": 0.00, "netFlow": 0.00, "gain": 0.00, "returnOnInvested": 0.0000, "gainPct": 0.0000, "twr": 0.0000, "xirr": 0.0000 }`

- **Period starts:**
  - `1D`: the previous close (`gain` = the Phase 3 dayChange).
  - `1W`: D − 7 days. `1M`: D − 1 month. `1Y`: D − 1 year.
  - `YTD`: December 31 of the previous year.
  - `ALL`: the day before the first trade.

  If the user had no position at the start, `startValue` is 0.
- `startValue` is valued at the end of `from`, with the valuation rules above. `endValue` is valued at today's
  quotes.
- `netFlow` = Σ buys (amount + fees) − Σ sells (amount − fees − taxes) with dates in (from, asOf].
- `gain` = endValue − startValue − netFlow.
- `returnOnInvested` = gain / (startValue + Σ buys with fees in (from, asOf]), or `null` when that base is 0. It always
  has the gain's sign, so it is the return % of the dashboard cards and of the Investments page. The TWR can have the opposite
  sign (up while little was invested, down after much more was added), so the pages don't show it.
- `gainPct` (Modified Dietz) = gain / (startValue + Σ flowᵢ × wᵢ), where wᵢ = (days from the flow to asOf) / (days
  in the period). It is `null` when the denominator is ≤ 0. This matches the sheet's "P/L S/M" and YTD columns.
- `twr`: time-weighted return over the period, cumulative (not annualized).
  - The period is split at every trade date, just before and just after that day's trades (since 2026-12-23).
  - Before the trades, the return is that of what was already held; the trades add only their fees and taxes. Until
    2026-12-23 a buy counted from the previous trade date, which diluted the growth in between.
  - Values at a trade date use the trade's own unit price for that instrument and the valuation rules for the others.
  - It is `null` when any sub-period has no value.
- `xirr`: money-weighted annualized return.
  - Cash flows: −startValue at `from`, −flow at each buy, +flow at each sell, +endValue at asOf.
  - Solved with Newton's method and a bisection fallback over [−0.9999, 10].
  - It is `null` for periods shorter than 30 days, with fewer than 2 flows, or when it doesn't converge.
- **Inception figures:**
  - `grossGain` = unrealizedGain + realizedGain.
  - `estimatedTax` is the Phase 3 per-position estimate by the Italian rules (docs/phase-3-investments.md, "Estimated
    tax": fund gains taxed alone, ETC/share gains net of all the losses). The total also carries `offsettableLosses`
    and `lossTaxCredit` from `/holdings` (always ≥ 0; not per instrument).
  - `netGain` = grossGain − estimatedTax − realizedTaxes.
  - Closed positions are listed with `open: false` (end value 0), so their realized result stays visible.
- Instrument entries with a `null` endValue (no quote) carry `null` gains. The totals sum the instruments that have
  values.

### `POST /import/prices?dryRun=true[&overwrite=false]` (text/csv)
**Removed** with docs/shared-instruments.md: prices belong to shared instruments and come only from the server's
sources. Kept below for the record.

Manual price history.
- **Columns** (header row required, comma or semicolon separator): `isin,date,close[,currency]`.
  - `date`: ISO `2024-03-28` or `28/03/2024`.
  - `close`: decimal point or comma, > 0, at most 6 decimals.
  - `currency`: defaults to the instrument's currency.
- **Validation:**
  - The instrument must exist (by ISIN), otherwise it's a row error. Dates must be past days (today or later is a row
    error).
  - Duplicate (isin, date) rows in the file are a row error on the second one.
- **Writing:** rows are stored with `source = MANUAL`.
  - An existing `PROVIDER` row is replaced.
  - An existing `MANUAL`/`SHEET` row is kept unless `overwrite=true`; kept rows count as skipped.
- **Limits:** at most 100,000 rows and 10 MB. All or nothing, with the same dry-run and error behaviour as the
  existing imports: a real import with row errors → 400.
- **Report:** `{ dryRun, rowsRead, inserted, replaced, skipped, instruments: [ { isin, name, from, to, rows } ], errors: [ {row, message} ], warnings: [...] }`

### `POST /import/sheet/net-worth?dryRun=true` (text/csv)
The "Storico Patrimonio" tab, downloaded as CSV.

> **Changed by docs/shared-instruments.md (V21):** the import now stores only the user's monthly reference figures
> and the liquidity comparison. The instrument columns are read but ignored (one warning), no `SHEET` closes are
> written any more (`pricesStored` is always 0, `instruments` empty), and V21 deleted the `SHEET` closes written
> before: they were one user's figures in shared prices, and justETF's reloaded history fills those days. The
> instrument-column rules below describe the earlier behaviour.

- **Layout:**
  - Header: `Date, Liquidity, <one column per instrument>, Investment…, Invested, Gains, Total`.
  - `Date` is `MM/yyyy`. Amounts look like `€ 1.004,34` (Italian format, `€`, possibly negative).
  - Instrument columns sit between `Liquidity` and the first column whose header starts with `Investment`.
- **Instrument columns:** matched to the instruments the user has traded, by exact name (the trade import created
  them with the sheet's names), then case-insensitively.
  - An unmatched column whose values are all 0 is ignored with a warning.
  - An unmatched column with values is an error.
- **For each month:**
  - Store `net_worth_reference` = (Liquidity, Investment total, Invested, Total).
  - For each instrument with value > 0: take the quantity held at the month's last day (from the user's trades).
    - If it's > 0, store a daily close = value / quantity (6 decimals), currency EUR, `source = SHEET`, dated the
      month's last day. It replaces a `PROVIDER` row and keeps a `MANUAL` row.
    - If the quantity is 0 but the value is > 0, it's a warning and nothing is stored.
  - The current month and future months are skipped with a warning, since their values are not month-end values yet.
- **Report:**
  `{ dryRun, months, firstMonth, lastMonth, pricesStored, references, instruments: [ {column, instrumentId, name} ], comparison: [ { month, sheetLiquidity, maneyLiquidity, difference } ], errors, warnings }`
  - `comparison` uses Maney's liquidity at each month end (same valuation rule), so the owner can spot a missing
    opening balance and fix it with a dated `POST /accounts/{id}/balance`.
- All or nothing; re-importing replaces the references and the SHEET closes it produced.

## Frontend (after Phase 2's UI lands: Mantine, i18n IT/EN)

- **Dashboard** (`/user/dashboard`, the landing page after login):
  - total and total net of tax, liquidity / investments / other split, allocation donut;
  - net-worth history chart: liquidity + investments stacked area, with invested as a line;
  - a month table, with a "Foglio" column and the difference when a reference exists;
  - range selector: 1Y / YTD / all.
- **Reports** (`/user/reports`):
  - income vs expense bars per month, with a savings-rate line;
  - the pivot table (months × categories, expandable subcategories);
  - top income and expense categories for the selected year or all time.
- **Investments page:**
  - the gain € and % (`returnOnInvested`) of the period chosen on the value chart, above the chart (since 2026-12-16;
    it was a separate strip for 1D/1W/1M/YTD/1Y/ALL, with XIRR, which the app no longer shows);
  - per-position period figures (in the position's details since 2026-12-16, columns before);
  - gross and net gain since inception.
- **Import page:** two more sections, "Storico prezzi (CSV)" and "Storico Patrimonio". The second shows the liquidity
  comparison table.
- **Charts:** `@mantine/charts` (Recharts underneath). Colours and number formats are consistent across charts, with
  EUR in Italian format.

## Out of scope

- Snapshots of illiquid assets over time.
- Tracking realized losses and their carry-forward (the "zainetto fiscale"). The estimated tax nets the open
  positions' losses against ETC/share gains (docs/phase-3-investments.md, "Estimated tax"), nothing more.
- Benchmarks.
- Dividends as a separate return component (they are income transactions).

## Clarifications (decided while building the imports)

**Price rows are global.** `instrument_price_daily` belongs to the shared instrument catalog, not to a user, like
`/api/instruments`. So:
- Any logged-in user can import prices for any catalog instrument.
- The "Storico Patrimonio" import writes closes only for instruments the user has traded.
- If both users import closes for the same instrument and month end, the last import wins for `SHEET` rows. That is
  acceptable: there are about two users, and a month-end price is the same for everyone.

**Provider rule.**
- Every provider write goes through `MarketDataUpserts.upsertDailyPrices`: today's row, the earlier closes of a quote
  and the history backfill. Its `on conflict` update now applies only `where source = 'PROVIDER'`.
- Imports write through `MarketDataUpserts.upsertImportedCloses`, which replaces only the sources the caller allows.
- Changing an instrument's symbol (Yahoo provider) now drops only the `PROVIDER` closes. `MANUAL`/`SHEET` closes belong
  to the ISIN and stay.

**Decimal separators** (every import: trades, prices, Storico Patrimonio).
- When both `.` and `,` appear, the last one is the decimal separator and the other groups thousands: `1.234,56` and
  `1,234.56` are both 1234.56; `€1,004.34` is 1004.34.
- A lone `,` or `.` is the decimal separator (`45,363817`, `4.41`). In "Storico Patrimonio" amounts, Italian
  thousands without decimals (`€ 1.004`, `1.004.567`) stay whole numbers.
- A decimal separator repeated (e.g. `1.234.56`, `1,234,56`) is a row error, not a guess.

**`POST /import/prices`** (removed, see above)
- The header must be the first non-blank row. Column names are case-insensitive, in any order.
- Closes are at most 13 integer digits (the column is `numeric(19, 6)`).
- A currency other than the instrument's is accepted, with one warning per ISIN and currency. Such closes are converted
  at the rate of their day.
- `overwrite=true` replaces `MANUAL` and `SHEET` closes.
- `instruments[].rows` counts the instrument's valid rows, stored or skipped.
- A dry run still reports the counts when there are row errors.
- The 10 MB limit is 10,000,000 characters.

**`POST /import/sheet/net-worth`**
- The header is looked for in the first 10 rows. `Data` and `Liquidità` are accepted as aliases.
- `Gains` is optional and never stored.
- An empty or `-` instrument cell means 0. An empty Liquidity/Investment/Invested/Total cell is a row error, as is an
  unreadable amount (e.g. `#N/A`). Amounts keep up to 4 decimals.
- A negative instrument value is ignored with a warning.
- Column errors use row 0: an unmatched column with values, a column matching two of the user's instruments, or two
  columns matching the same instrument.
- A month-end `MANUAL` close is kept, with one warning per instrument.
- Report fields:
  - `months` counts every month row read, the skipped current and future months included.
  - `references` counts the months stored.
  - `pricesStored` counts the closes written: inserted, or replacing `PROVIDER`/`SHEET`.
  - `comparison.difference` = `maneyLiquidity` − `sheetLiquidity`. Both Maney figures are `null` when a non-zero
    balance has no exchange rate at that date.
- Re-importing replaces the references and `SHEET` closes for the months in the file. It deletes nothing:
  - References for months missing from the new file stay.
  - `SHEET` closes the new file no longer produces stay, since such a row may come from the other user's import.
- `maneyLiquidity` comes from `NetWorthService.liquidityAtMonthEnds(userId, months)`, the month-end form of
  `liquidityAt(userId, date)` computed in one pass (one query and one FX load for all months): `Optional<BigDecimal>`
  in EUR, archived accounts included, empty when a non-zero balance has no exchange rate at that date. It rounds each account to cents
  before summing, like the history, so the comparison matches the history's `liquidity`.

## Clarifications (decided while building the reports)

**Valuation**
- "Today" is the date in Europe/Rome. The current net worth and the current month of the history count postings dated
  up to today: a future-dated transaction is not in today's balance (it is in `/api/accounts`, which sums everything).
- Today's price is the latest quote only, as in `/holdings`, also for the history's current month, so its last point
  matches `/reports/net-worth`. Without a quote, the position has `value: null`. Past days always find a value for an
  open position, since the last trade's price is the final fallback.
- A close whose currency has no FX rate at its date counts as no close: the trade-price fallback applies.
- Money is rounded to cents per account and per position, then summed, so rows add up to totals.
- **Invested** sums the cost basis of the positions that have a value, in the current net worth (`costBasis`) and in
  the history. Otherwise a missing price would make `gains` lose the whole cost.
- A non-EUR account without an FX rate at the date has `balanceEur: null` and is left out of `liquidity` (current
  figure and history). `liquidityAt` returns empty instead (see the import's clarifications).
- An illiquid asset without an FX rate has `value: null` and is not summed.

**`GET /reports/net-worth`**
- `allocation[].pct` is null when the total is 0. Negative liquidity (e.g. an overdrawn account) stays a negative entry.

**`GET /reports/net-worth/history`**
- Default `from` with an explicit `to` before the first data → `months: []` (not 400). The default `from` is clamped
  to 240 months before `to`.
- Validation (malformed month, future month, `from` > `to`, more than 240 months) runs before the "no data → `[]`"
  rule.
- An explicit `from` before the first data lists those months at zero.

**`GET /reports/cash-flow`**
- Default `from` is January of `to`'s year (so `?to=2025-06` alone means 2025-01..2025-06). Future months are allowed.
  Malformed months → 400.
- The "other" subcategory row (`categoryId: null`, `name: null`) is listed only when the category also has real
  subcategory rows in the range; a category used only directly has `subcategories: []`, since its "other" row would
  repeat the category row.
- Subcategory rows are sorted by `total` ascending like the categories; ties by name, "other" last.
- `income`/`expense` sum the top-level rows' rounded monthly cells (the uncategorized row included). A counted
  transaction whose currency has no rate at its date is left out.

**`GET /reports/performance`**
- `1D` starts on the previous weekday. Its `startValue` is the quantity held at the end of that day × the price the
  `/holdings` day change starts from (docs/phase-3-investments.md, "Day change"): the quote's `previousClose` at the
  rate of its own day, else the newest stored close before the quote's day at the rate of its date. So with no trade
  today `gain` is the `/holdings` day change. With neither, the valuation rules apply (and the day change is null).
- `ALL` of an instrument starts the day before that instrument's first trade; `ALL` of the total, the day before the
  first trade of any instrument. Without trades, `ALL.from` = `asOf`.
- **TWR flows:** a day's trades are a sub-period of their own, from the value of what was held before them to the value
  after them, both at the day's trade price: (V_after + sells) / (V_before + buys) − 1. With sells taken out at its
  start, selling a whole position would make it −100%. Sub-periods with nothing invested and nothing at the end are
  skipped; `twr` is null when there is no invested sub-period at all, or a sub-period has a base ≤ 0.
- On a trade date, the traded instrument is valued at that day's last trade price (the boundary value). Other
  instruments use the valuation rules (closes, else last trade price).
- **XIRR** counts the non-zero flows: −startValue (if any), the trades, +endValue (if any). It needs flows of both
  signs. Where the period is too short for it, the Investments page says so instead of showing a dash. A closed
  position's round trip inside the period gives an XIRR (e.g. +14.8% in 28 days → 5.0448). The root
  search runs in `double` (rate only; money stays `BigDecimal`).
- Totals (periods and inception figures) cover the instruments whose `endValue` is not null, closed ones included
  (end value 0). `total.realizedGain` therefore leaves out the realized gain of open positions without a quote, so
  that `grossGain = unrealized + realized` holds.
- Instrument entries without a quote: `endValue`, `gain`, `returnOnInvested`, `gainPct`, `twr`, `xirr`, `grossGain`, `netGain` and
  `estimatedTax` are null; `startValue`, `netFlow`, `realizedGain` and `realizedTaxes` are still given.

# Phase 7: portfolio analysis (design and contract)

Goal: analysis of the investments like getquin's, within what the owner chose on 2026-12-11:
- **Breakdowns** of the portfolio by country, region, sector and currency, looking inside each ETF through the
  country and sector weights the user types from its factsheet.
- **Value over time**: a daily chart of the portfolio's market value against the money invested in it, plus a
  breakdown of the gain.

Out of scope (the owner may ask later): benchmarks, risk metrics (volatility, drawdown, Sharpe), TER and costs,
single-stock look-through and ETF overlap (that needs the issuers' holdings files), dividends (the owner's ETFs all
accumulate), AI analysis.

## Packages and ownership

| Package | Owns | Depends on |
|---|---|---|
| `marketdata` | Each instrument's exposure (country and sector weights). Global like the instruments: any user can edit it, as they can edit the instrument. | — |
| `reporting` | The exposure report and the portfolio history (value over time). | `marketdata` (through `PriceService` and a read method for the exposures), `investments` (trades) |

## Data model (`V10__instrument_exposure.sql`)

```sql
create table instrument_exposure (
    instrument_id bigint       not null references instrument (id) on delete cascade,
    dimension     varchar(16)  not null,  -- COUNTRY | SECTOR
    key           varchar(32)  not null,  -- ISO 3166-1 alpha-2 country, or a Sector name
    weight        numeric(7, 4) not null check (weight > 0 and weight <= 100),  -- percent
    primary key (instrument_id, dimension, key)
);
alter table instrument add column exposure_updated_at timestamptz;
```

- **Countries:** ISO 3166-1 alpha-2 codes, upper case, validated against `java.util.Locale.getISOCountries()`.
- **Sectors:** an enum `Sector` with the 11 GICS sectors: `COMMUNICATION_SERVICES`, `CONSUMER_DISCRETIONARY`,
  `CONSUMER_STAPLES`, `ENERGY`, `FINANCIALS`, `HEALTH_CARE`, `INDUSTRIALS`, `INFORMATION_TECHNOLOGY`, `MATERIALS`,
  `REAL_ESTATE`, `UTILITIES`.
- A dimension's weights add up to at most 100 (tolerance 0.05, factsheets round). What is missing is **"Altro"**
  (other) in the reports: the factsheet's tail of small countries, or cash.
- An instrument without any weight for a dimension is **unclassified** for it.
- **Region** and **currency** are derived from the country through a static table in `marketdata`
  (`CountryInfo`), not typed:
  - Regions: `NORTH_AMERICA`, `EUROPE` (EU, EEA, UK, Switzerland), `JAPAN`, `ASIA_PACIFIC_DEVELOPED` (Australia,
    New Zealand, Hong Kong, Singapore, Israel), `EMERGING_MARKETS` (everything else), following MSCI's split.
  - Currency: the country's currency (euro-area countries → EUR, US → USD, GB → GBP, ...). Unknown → `OTHER`.

## API (all under `/api`; 401 without a session)

### `GET /instruments/{id}/exposure`
```json
{ "instrumentId": 1, "updatedAt": "2026-12-11T10:00:00Z",
  "countries": [ { "key": "US", "weight": 63.20 }, { "key": "JP", "weight": 5.10 } ],
  "sectors":   [ { "key": "INFORMATION_TECHNOLOGY", "weight": 26.40 } ] }
```
Sorted by weight, descending. 404 for an unknown instrument. Empty lists when nothing was typed.

### `PUT /instruments/{id}/exposure`
Body: `{ "countries": [ {"key","weight"} ], "sectors": [ {"key","weight"} ] }` (both lists required, possibly
empty; at most 100 entries each). Replaces both dimensions and sets `exposure_updated_at`. 400 when:
- a key is unknown or repeated in its list (`code: EXPOSURE_KEY`);
- a weight is ≤ 0, > 100 or has more than 2 decimals (Bean Validation);
- a list adds up to more than 100.05 (`code: EXPOSURE_TOTAL`).

Returns the saved exposure (same shape as GET).

### `GET /reports/exposure`
The user's **open positions today**, valued as `/holdings` does (latest quote), split across each dimension:
```json
{ "asOf": "2026-12-11", "currency": "EUR", "refreshing": false,
  "total": 12345.67,
  "dimensions": {
    "COUNTRY":  { "slices": [ { "key": "US", "value": 7000.00, "weight": 0.5670 }, ..., { "key": "OTHER", ... } ],
                  "unclassified": { "value": 345.67, "weight": 0.0280 } },
    "REGION":   { ... }, "SECTOR": { ... }, "CURRENCY": { ... } },
  "instruments": [ { "instrumentId": 1, "name": "", "isin": "", "assetClass": "EQUITY", "value": 0.00,
                     "weight": 0.0000, "countries": true, "sectors": false } ] }
```
- Each position's value is split by its weights; the remainder up to 100 goes to the `OTHER` slice.
- A position not classified for a dimension goes to that dimension's `unclassified`, not to `OTHER`.
- **Non-equity instruments:** for `SECTOR`, instruments whose asset class is not `EQUITY` count as one slice named
  after their asset class (`ASSET_CLASS_BOND`, `ASSET_CLASS_COMMODITY`, `ASSET_CLASS_MONEY_MARKET`, ...) unless the
  user typed sector weights for them. Countries are not defaulted (a gold ETC has none: it stays unclassified unless
  the user types one).
- `REGION` and `CURRENCY` slices come from the country slices; `OTHER` country stays `OTHER`.
- Slices sorted by value, descending, with `OTHER` last. Weights are fractions of `total` (4 decimals); the slices
  plus `unclassified` add up to `total` (rounding put on the largest slice).
- Positions without a quote (null value) are left out and listed in `instruments` with `value: null`.
- `instruments` lists every open position, by value descending, so the UI can show which ones still need weights.

### `GET /reports/portfolio-history?range=1M|3M|YTD|1Y|ALL`
Daily value of the investments, for the chart. Default `range=1Y`.
```json
{ "from": "2025-12-11", "to": "2026-12-11", "interval": "DAY",
  "points": [ { "date": "2025-12-11", "value": 1000.00, "invested": 900.00, "estimated": false } ] }
```
- `value`: the positions' market value at the end of each day, by the Phase 4 valuation rules (today: latest quote).
- `invested`: the cost basis of the open positions that day (Phase 4's "Invested"), so `value − invested` is the
  unrealized gain, as in the net worth history.
- `estimated`: true if any position that day was valued at a trade's price instead of a close.
- A day where some position has no value at all is left out (`points` may have gaps).
- `ALL` starts the day before the first trade. When the range has more than 400 days, `interval` is `WEEK`: one point
  per ISO week (its last day with a value) plus `to`.
- 1M/3M/1Y go back from today by calendar months/years; YTD starts on December 31 of the previous year.
- A user without trades gets `points: []`.

### Gain breakdown
`GET /reports/performance` gains in `total` (and per instrument) a `fees` field: the sum of the trades' fees, from
the first trade. The UI shows the breakdown from the existing fields: unrealized (= grossGain − realizedGain),
realized, fees paid, taxes paid (realizedTaxes), estimated tax, net. Fees are already inside the gains (buys' cost
includes them, sells' proceeds exclude them): the card shows them as "di cui commissioni", not as a further
subtraction.

## Frontend

- **Instruments page:** each instrument gets an "Esposizione" action that opens an editor with two lists (Paesi,
  Settori): a searchable select (country names from `Intl.DisplayNames` in the UI language; sector labels from
  i18n) and a percentage input per row, add/remove rows, and the running total with "Altro: x%". Saving shows the
  backend's coded errors on the right row. A hint says where to find the weights (the ETF's factsheet or issuer page).
- **Investments page:** a new **"Analisi"** section (or tab, whichever fits the page):
  - **Value over time:** an area chart (`@mantine/charts`) of value and invested, with a range selector
    (1M/3M/YTD/1Y/Tutto) and a tooltip with date, value, invested and gain; estimated points marked.
  - **Gain breakdown:** a card with unrealized, realized, fees, taxes paid, estimated tax and net, from
    `/reports/performance`.
  - **Breakdowns:** a segmented control Paese / Regione / Settore / Valuta, a donut chart plus a table (name, value,
    %), "Altro" and "Non classificato" shown greyed. Below: the instruments still unclassified for the chosen
    dimension, each linking to its exposure editor.
- All strings in `it.json` and `en.json` (same keys); money, percentages and dates through `utils/format.ts`;
  country names through `Intl.DisplayNames`, wrapped in a helper in `utils/` with a unit test.
- Mobile (375 px) must work: the donut above the table, the chart full width.

## Tests

- Integration (real Postgres): exposure PUT/GET and every 400; exposure report with two ETFs (one partially
  classified, one unclassified, one non-equity) checking slices, OTHER, unclassified and that weights add up;
  portfolio history for 1M with closes and a gap, ALL switching to WEEK past 400 days; another user's positions never
  counted; `fees` in performance.
- Unit: the country→region/currency table, the splitting and rounding.
- Frontend: vitest for the helpers (country names, slice ordering if done client-side).

## Clarifications (decided while building the backend)

- `instruments[].sectors` in `/reports/exposure` means "classified for SECTOR": true also for a non-equity instrument
  without weights, which lands in its `ASSET_CLASS_*` slice. `countries` means "has country weights" and covers
  REGION and CURRENCY. The "still to classify" list for a dimension is the instruments with that flag false.
- `value`/`weight` are null without a quote; `unclassified.weight` is null when `total` is 0.
- Weights adding up to between 100 and 100.05 are scaled to 100 in the report, so `OTHER` is never negative.
- **Regions** follow the explicit list above, not MSCI's emerging/developed status: the whole EU/EEA, the UK,
  Switzerland and the European microstates are `EUROPE` (so Poland, Greece, Czechia and Hungary are Europe).
- **Currency:** euro area (Bulgaria included from 2026) and euroised states → EUR; other countries from the JDK's
  ISO 4217 table; none → `OTHER`.
- Rounding difference goes to the largest slice before rounding (ties: first key alphabetically).
- `fees` in the performance totals covers the same instruments as the other totals (those with a value today).
- `/portfolio-history`: also refreshes stale quotes (today's point uses them); days with nothing held are points
  with value 0 and invested 0; gaps happen in practice only today, for an open position without a quote. PUT exposure
  locks the instrument row and bumps its `updated_at`.
- `EXPOSURE_KEY` carries `dimension`, `index` (0-based row) and `key`; `EXPOSURE_TOTAL` carries `dimension` and
  `total`. Keys are trimmed and upper-cased.

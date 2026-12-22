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

### `PUT /instruments/{id}/exposure` (removed)

Removed with docs/shared-instruments.md: weights are read only by the server (justETF by ISIN, or an issuer page linked
before). Kept below for the record.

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

### `GET /reports/portfolio-history?range=1D|1W|1M|3M|YTD|1Y|ALL` or `?from=YYYY-MM-DD&to=YYYY-MM-DD`
Value of the investments over time, for the chart. Default `range=1Y`.
```json
{ "from": "2025-12-11", "to": "2026-12-11", "interval": "DAY", "session": null,
  "points": [ { "date": "2025-12-11", "at": null, "value": 1000.00, "invested": 900.00, "estimated": false,
                "gain": 0.00, "returnOnInvested": 0.0000, "bought": 0.00 } ] }
```
- `value`: the positions' market value at the end of each day, by the Phase 4 valuation rules (today: latest quote).
- `invested`: the cost basis of the open positions that day (Phase 4's "Invested"), so `value − invested` is the
  unrealized gain, as in the net worth history.
- `estimated`: true if any position that day was valued at a trade's price instead of a close.
- `at`: the moment of a point within a day (see 1D and "Detail within the days" below); null at the end of a day.
- `gain`: what the investments earned from the end of `from` up to the point, without the money put in or taken out by
  the trades in between; `returnOnInvested`: that gain over the value at the start plus the buys, a fraction. Same rule
  as `/reports/performance`, so the last point of a range has that period's figures. For 1D they start from the
  positions held at the end of the day before D, at the base prices. Null when the start has no value
  (`returnOnInvested` also when nothing was put in).
- `bought`: the buys since the start, fees included, so the UI can work out the gain between any two points.
- A day where some position has no value at all is left out (`points` may have gaps).
- `ALL` starts the day before the first trade. When the range has more than 400 days, `interval` is `WEEK`: one point
  per ISO week (its last day with a value) plus `to`.
- 1W starts 7 days before today; 1M/3M/1Y go back from today by calendar months/years; YTD starts on December 31 of
  the previous year. All of them are daily (`DAY`) and end today.
- **Custom range** (`from` and `to`, both required when either is given; `range` is then ignored): a point at the end
  of every day from `from` to `to`, `WEEK` past 400 days exactly like the other ranges. The end of `to` is valued by
  the closes when `to` is before today, by the latest quotes when it is today. 400 when only one of them is given, a
  date does not parse, `from` is after `to`, `to` is after today (Europe/Rome) or `from` is before 2000-01-01.
- An unknown `range` is a 400.

**Detail within the days** (since 2026-12-22): a `DAY` range up to 8 days long also has a point every hour, one up to
31 days every 3 hours, on the days whose intraday quotes are stored (see below), whatever the range is called.
- The moments are round times counted from the market open on the market zone's clock (9:00, 10:00... or 11:00, 14:00,
  17:00, 20:00), before the market close. One exists only when an instrument held that day was quoted in the step before
  it, so a day without stored quotes, a weekend or an hour with the server off adds none.
- Each instrument is at its newest quote of that day before the moment, else at the price of the end of the day before,
  else at a trade's price (`estimated`). Prices convert at the ECB rate of the day.
- Positions, `invested` and the money put in or taken out are those of the end of the day, as in 1D.
- Every day still ends with its close (`at` null), so the ends of the days are the same as in the longer ranges. Today
  ends at its newest quote, whose time is in `at` when today has such moments.
- The first day has only its end: the range starts there.
- Of the quotes in each step only the last is read from the database (with the app open there is one a minute).
- In the chart every day is as wide as the others and its points share it evenly, so nights take no room.

Why: on 2026-12-22 the owner asked for more than closing prices where they exist, hourly on a week and every few hours
on a month.
- A user without trades gets `points: []`.

**1D (`interval: "INTRADAY"`)**: the value during the last session with quotes; `from` = `to` = that session day, and
every point has `date` = the session day and `at` = its moment (ISO instant).
- Session day D: the market-zone date (`maney.market-data.market-zone`) of the newest quote among the latest quotes of
  the instruments held today. On a weekend or holiday that is the last day with a quote; with no quote at all it is
  today with no points.
- `session`: `{ "opensAt", "closesAt" }`, D's `market-open` and `market-close` (null for the other ranges). The chart's
  time axis spans it all, so a day that isn't over leaves the rest empty.
- Positions: those held at the end of D (trades have a date, not a time). `invested` is their cost basis, the same
  on every point. `estimated` is always false.
- Each position starts at a base price: when its latest quote is dated D, the price the holdings' day change starts
  from (the quote's previous close, else the newest stored close before D, see docs/phase-3-investments.md, "Day
  change"); when that quote is older, its price (it did not trade on D); without a quote, the last close before D (at
  most 31 days old).
- Points: D's market open (`maney.market-data.market-open`) at the base prices; then one per stored intraday quote
  time on D across the held instruments, each instrument at its newest intraday price up to that moment, else its
  base; quote times are bucketed to 5 minutes (the last one of each bucket is kept, so a day has at most ~170 points);
  the last point is the latest quotes, so it equals the value the holdings show.
- Prices convert to EUR at the ECB rate of the day they were quoted on, like the holdings do for quotes (D for the
  intraday prices; the quote's own day for a latest quote older than D). A previous-close base converts at the rate of
  the previous close's own day (the trading day before the quote's day, as the holdings' day change and the 1D
  performance do), a close fallback at the rate of the close's date. When every held instrument's latest quote is dated
  D, the first point is the 1D performance's `startValue` and the last minus the first is the holdings' day change; an
  instrument whose quote predates D starts at that quote's price, so it adds nothing to the chart while the holdings
  may still show that older quote's day change.
- A moment where some held instrument has no price at all is left out, like a day in the daily ranges.

**Intraday quotes (`V19__instrument_quote_intraday.sql`)**: `instrument_quote_intraday (instrument_id, quoted_at,
price, currency)`, primary key `(instrument_id, quoted_at)`. Every quote `MarketDataStore.saveQuote` actually stores
(same instrument key guard as the latest quote) is also inserted there, once per `quoted_at` (`on conflict do
nothing`). The hourly scheduled refresh deletes rows older than 100 days (14 until
2026-12-22; no source gives past ones); a symbol change deletes the instrument's rows
with its latest quote. Other packages read them through `PriceService.intraday`. Hourly runs give about 15 quote times
a day, more when someone has the app open (quotes refresh at most every minute then).

Why: on 2026-12-15 the owner asked for day and week tabs and a date range on the value chart.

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
    (1D/1W/1M/3M/YTD/1Y/Tutto, opening on 1D, and a custom date range, also selected by dragging the mouse across the chart) and the gain in € and % of the period shown above it, up to the point under the mouse or the finger (a finger only reads values, it never selects dates); estimated points marked.
  - **Gain breakdown:** a card with unrealized, realized, fees, taxes paid, estimated tax and net, from
    `/reports/performance`.
  - **Breakdowns:** a segmented control Paese / Regione / Settore / Valuta, a donut chart plus a table (name, value,
    %), "Altro" and "Non classificato" shown greyed; the 15 largest have a row, the smaller ones go into
    "Altro". The unclassified row's help names its instruments (until 2026-12-16 they were listed below the table).
- All strings in `it.json` and `en.json` (same keys); money, percentages and dates through `utils/format.ts`;
  country names through `Intl.DisplayNames`, wrapped in a helper in `utils/` with a unit test.
- Mobile (375 px) must work: the donut above the table, the chart full width.

## Tests

- Integration (real Postgres): exposure PUT/GET and every 400; exposure report with two ETFs (one partially
  classified, one unclassified, one non-equity) checking slices, OTHER, unclassified and that weights add up;
  portfolio history for 1M with closes and a gap, ALL switching to WEEK past 400 days; another user's positions never
  counted; `fees` in performance. Ranges (2026-12-15): 1W; custom daily, weekly past 400 days and every 400; 1D with
  intraday quotes of two instruments (buckets, base prices, an instrument without intraday quotes, last point = latest
  quotes, constant invested), 1D on a weekend using Friday, another user's data never shown; `saveQuote` writing
  intraday rows and the 100-day retention. Detail within the days
  (2026-12-22): the hours of a week, the three hours of a month, days without quotes, winter time.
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

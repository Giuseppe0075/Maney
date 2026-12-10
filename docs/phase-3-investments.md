# Phase 3: investments (design and contract)

Goal: replace the spreadsheet's investment tracking ("Log Transazioni" tab, `GOOGLEFINANCE` prices) with live
holdings. Prices refresh about every minute during market hours from a free source behind a swappable interface.
Scope decided with the owner: EU-listed ETFs/ETCs, base currency EUR, Italian tax (26%, 12.5% for government bonds).

This document is the contract between the backend packages and the frontend. Change it (and tell the tech lead)
before changing a shape described here.

## Packages and ownership

| Package | Owns | Depends on |
|---|---|---|
| `marketdata` | Instrument catalog, quotes, daily prices, FX rates, the price/FX providers, refresh jobs | — |
| `investments` | Trades (buy/sell) and holdings | `marketdata` (reads), `ledger` |
| `importer` | Import of the sheet's "Log Transazioni" tab | `investments`, `marketdata` |

`ledger` gains two transaction kinds, `BUY` and `SELL`. They are created only by `investments` (never through
`/api/transactions`), have exactly one posting on the cash account and never count as income/expense.

## Data model (`V3__investments.sql`)

- `instrument`: global catalog shared by all users (reference data, not personal data). `isin` unique, `name`,
  `symbol` (provider symbol such as `IWDA.AS`; nullable: an instrument without a symbol has no live price),
  `exchange`, `currency` (currency the quote is in), `asset_class` (`EQUITY`, `BOND`, `COMMODITY`, `MONEY_MARKET`,
  `OTHER`), `tax_rate` (0.26 by default).
- `instrument_quote`: latest quote per instrument: `price`, `currency`, `previous_close`, `quoted_at` (market time),
  `fetched_at`, `source`.
- `instrument_price_daily`: one close per instrument and day (history for reporting; today's row is updated by
  every refresh).
- `fx_rate`: ECB reference rates, `rate` = units of `currency` per 1 EUR, one row per day and currency.
- `trade`: `transaction_id` (the ledger transaction, 1:1, cascade delete), `instrument_id`, `side`, `quantity`,
  `amount` (gross amount in the cash account's currency, without fees and taxes), `fees`, `taxes`.

Amounts: money `numeric(19,4)`, prices `numeric(19,6)`, quantities `numeric(24,8)`, FX rates `numeric(19,8)`.

## Trades and the ledger

A trade is entered as **quantity + gross amount** (what the broker shows), not as a price: prices in the sheet and in
broker apps are rounded, the amount is exact. Unit price = amount / quantity (derived).

| Side | Cash posting on the account | Notes |
|---|---|---|
| BUY | −(amount + fees) | taxes must be 0 |
| SELL | +(amount − fees − taxes) | taxes = capital-gains tax withheld by the broker |

Rules:
- Trades come from EUR accounts only in this phase (400 otherwise).
- A sell may not exceed the quantity held on its date. Creating, editing or deleting a trade re-checks the whole
  history of that instrument for the user (400 on create/update, 409 on delete if a later sell would become invalid).
- `PUT`/`DELETE /api/transactions/{id}` on a BUY/SELL transaction → 409 ("Edit it from the trades").

Holdings (per user and instrument, trades in date order, then id), **weighted average cost** (Italian "costo medio
ponderato"):
- BUY: quantity += q; cost += amount + fees.
- SELL: avgCost = cost / quantity; soldCost = avgCost × q; realizedGain += (amount − fees) − soldCost;
  realizedTaxes += taxes; quantity −= q; cost −= soldCost.
- Market value = quantity × latest price converted to EUR (ECB rate on or before the quote date). No quote or no
  rate → market value and everything derived from it are `null`.
- Unrealized gain = market value − cost. Estimated tax = max(gain, 0) × tax_rate. Net gain = gain − estimated tax.
- Day change = quantity × (price − previous close), in EUR.

## API

All under `/api`, user-scoped, errors as RFC 9457 problems. Money in responses is rounded to 2 decimals, prices to
4 (6 for prices under 1), quantities as stored (trailing zeros stripped), percentages as percent values with 2
decimals (`14.7` means 14.7%).

### marketdata
- `GET /instruments` → `InstrumentResponse[]`:
  `{id, isin, name, symbol, exchange, currency, assetClass, taxRate, quote: {price, currency, previousClose, quotedAt, fetchedAt} | null}`
- `POST /instruments` `{isin, name, symbol?, exchange?, currency, assetClass, taxRate?}` → 201. ISIN must be a valid
  ISIN (12 chars, check digit); duplicate ISIN → 409. After commit the quote and the price history are fetched in the
  background.
- `PUT /instruments/{id}` (same body) → 200; `DELETE /instruments/{id}` → 204, 409 if trades use it.
- `GET /instruments/lookup?q=<ISIN or name>` → `[{symbol, name, exchange, type}]` from the provider; 503 if the
  provider is unreachable.
- `POST /instruments/{id}/refresh` → fetches the quote now, returns `InstrumentResponse`; 503 if unreachable.

### investments
- `POST /trades` `{date, side, instrumentId, accountId, quantity, amount, fees?, taxes?, note?}` → 201
  `TradeResponse {id, transactionId, date, side, instrumentId, accountId, quantity, amount, fees, taxes, unitPrice, cashAmount, note}`
  (`cashAmount` is the absolute value of the cash posting).
- `GET /trades?instrumentId&accountId&from&to&page&size` → `PageResponse<TradeResponse>` (newest first).
- `GET|PUT|DELETE /trades/{id}`.
- `GET /holdings?includeClosed=false` →
  `{currency: "EUR", lastQuoteAt, totals: {costBasis, marketValue, unrealizedGain, unrealizedGainPct, estimatedTax, netGain, dayChange, realizedGain}, positions: [{instrumentId, name, isin, symbol, assetClass, quantity, averageCost, costBasis, quotePrice, quoteCurrency, quotedAt, price, marketValue, unrealizedGain, unrealizedGainPct, estimatedTax, netGain, dayChange, dayChangePct, realizedGain, realizedTaxes, weightPct}]}`.
  `price` is the quote converted to EUR. Totals sum only positions that have a value; `marketValue` total is null only
  if no position has one.

### importer
- `POST /import/sheet/trades?accountId=<cash account>&dryRun=true|false`, body = the "Log Transazioni" tab as CSV.
  Same rules as the movement import (dry run by default, all-or-nothing, import keys, row-numbered errors).
  Report: `{dryRun, rowsRead, trades, duplicates, firstDate, lastDate, newInstruments[], positions: [{instrument, quantity, invested}], errors[], warnings[]}`.
- Sheet layout (header row has `Data`, `Ticker`, `Quantità`): trades in columns `Data, Ticker, Quantità,
  Prezzo d'acquisto, Commissioni, Valore di carico, Totale`; to the right, an instrument list with its own header
  `Ticker, Valuta, Asset, Prezzo - Metodo 1 (G. Finance), Prezzo - Metodo 2 (ISIN), …, Tassazione`. A trade's
  `Ticker` is the instrument's name in that list. Fees = `Commissioni`. Buy amount = `Totale` − fees (the cash
  actually paid, whatever "Valore di carico" includes); without `Totale`, `Valore di carico`, then quantity × price; a
  `Valore di carico` matching neither is a warning. A negative quantity is a sell: amount = |`Valore di carico`|, no
  taxes, always a warning to check it. Google Finance symbols map to Yahoo (`AMS:IWDA` → `IWDA.AS`,
  `LON:` → `.L`, `ETR:` → `.DE`, `BIT:` → `.MI`, `EPA:` → `.PA`, `SWX:` → `.SW`); unknown or empty → no symbol
  (warning). `Asset`: `Stock`→EQUITY, `Materie Prime`→COMMODITY, `Obbligazioni`/`Bond`→BOND, else OTHER.
  `Tassazione` `26,0%` → 0.26. Instruments are matched by ISIN and created when missing.

## Price and FX providers

`PriceProvider` (swappable; `maney.market-data.price-provider=yahoo`):
`Map<String, Quote> latest(Collection<String> symbols)`, `List<DailyClose> history(String symbol, LocalDate from)`,
`List<InstrumentCandidate> search(String query)`.
Yahoo implementation: chart API `https://query1.finance.yahoo.com/v8/finance/chart/{symbol}` (quote from `meta`,
history with `interval=1d`), search API `https://query1.finance.yahoo.com/v1/finance/search`. A browser-like
User-Agent, 10 s timeouts. Quotes in `GBp`/`GBX` are pence: divide by 100, currency `GBP`. A failing symbol is
logged and skipped; it never fails the whole refresh.

`FxRateProvider`: ECB `eurofxref-daily.xml`, `eurofxref-hist-90d.xml`, `eurofxref-hist.xml`.

Jobs (all off when `maney.market-data.enabled=false`, which tests set):
- Quotes: every `refresh-interval` (60 s) while the market is open (`market-open`–`market-close`, weekdays, in
  `market-zone`, default 08:00–22:00 Europe/Rome); when closed, at most once an hour. Also once at startup.
- Price history: when an instrument is created, backfill daily closes from `history-from` (2024-01-01).
- FX: at startup if rates are missing or stale (full history from `history-from` when the table is empty, else from
  the day after the latest stored rate, using the smallest ECB feed that covers it), then every weekday at 16:30
  Europe/Rome.

## Frontend
- "Investimenti" page: holdings table and totals, refreshed every 60 s while the page is visible; quote age shown.
- Trade form (buy/sell): instrument, cash account, date, quantity, amount, fees, taxes (sell only), note; shows the
  derived unit price.
- Instruments page: list with latest quote, add by ISIN using lookup, edit symbol/tax rate, refresh now.
- Import page: second section for "Log Transazioni" with a cash-account picker.

## Clarifications (agreed during the build)
- `newInstruments` in the trade import report is a list of instrument names (strings), like `newAccounts`.
- Holdings: `averageCost` is null for closed positions; `costBasis` and `realizedGain` are never null (0 when closed),
  per position and in the totals. `lastQuoteAt` is null when no position has a quote. Totals have no `dayChangePct`.
- Lookup candidates: `name`, `exchange` and `type` may be null; the lookup returns no currency.
- Trade dates cannot be in the future (400), in the API and in the import.
- Decimal values travel as JSON numbers.
- Holdings: `totals.realizedGain` includes fully closed positions even with `includeClosed=false`; the other totals sum
  the listed positions.
- Trades on the same date apply in entry order (by id): a sell entered before the buy of the same day is an oversell.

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
  `symbol` (optional provider symbol such as `IWDA.AS`, needed only with a provider that works by symbol; the
  default provider works by ISIN and uses the symbol, when it has one, to find the Google Finance listing), `exchange`, `currency` (currency the quote is in), `asset_class` (`EQUITY`, `BOND`, `COMMODITY`, `MONEY_MARKET`,
  `OTHER`), `tax_rate` (0.26 by default), `tax_treatment` (`V20`: `FUND` or `OTHER`, see "Estimated tax"; existing
  rows got `OTHER` for `COMMODITY`, else `FUND`), `history_loaded_at` (`V4`: when the price history was backfilled; null =
  backfill pending, cleared when a symbol change makes the stored prices belong to another listing; `V18` set it on
  every instrument that existed then, see "Price history").
- `instrument_quote`: latest quote per instrument: `price`, `currency`, `previous_close`, `quoted_at` (market time),
  `fetched_at`, `source` (the venue, `XETR`/`XFRA`/`XGAT`, `GOOGLE:{exchange}` such as `GOOGLE:AMS`, or the provider name).
- `instrument_price_daily`: one close per instrument and day (history for reporting; today's row is updated by
  every refresh). `source` (`V5`, `V18`): `PROVIDER` (live provider), `MANUAL` (price import), `SHEET` (the sheet's
  month ends) or `HISTORY` (justETF's price history).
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
- Unrealized gain = market value − cost. Net gain = gain − estimated tax (below).
- Day change = quantity × price × EUR rate of the quote's day − quantity × previous close × EUR rate of the previous
  close's day (each rounded to cents first, so day change = market value − value at the previous close). The previous
  close's day is the trading day (weekday, `MarketCalendar.previousTradingDay`) before the quote's day, and its rate
  is the latest ECB rate on or before it (the quote day's rate when none that old is known). Exchange holidays are
  ignored, so after a holiday the previous close converts at the holiday's rate. When the quote has no previous close
  (e.g. Deutsche Börse fallback quotes), the previous price is the newest stored daily close strictly before the
  quote's day (at most 31 days old), in its own currency, at the ECB rate on or before that close's date; with neither,
  the day change is null (`PriceService.previousCloseEurPrices`, the one rule shared with the 1D performance and the
  1D chart). For EUR quotes with a previous close this is quantity × (price − previous close). `dayChangePct` is the change of the EUR price per unit, (price × rate −
  previous close × previous rate) / (previous close × previous rate): for EUR quotes the quote's own change, for other
  currencies it includes the exchange-rate move, consistently with `dayChange`. The 1D performance and the 1D chart
  start from the same previous-close values (docs/phase-4-reporting.md, docs/phase-7-analysis.md).

### Estimated tax
What the user would pay if every position with a value were sold today, by the Italian rules for an individual
(`CapitalGainsTax`, computed once in `HoldingsService` and summed by performance, net worth and dashboard):
- Gains on funds and ETFs (UCITS, `tax_treatment = FUND`) are *redditi di capitale*: taxed position by position at the
  instrument's `tax_rate` and never reduced by any loss.
- Losses on funds/ETFs, and gains and losses on ETCs, shares and certificates (`OTHER`), are *redditi diversi*: those
  losses offset those gains.
- So, per user: L = Σ |gain| of every position with a loss (FUND or OTHER); G = Σ gain of the OTHER positions with a
  gain; f = max(0, G − L) / G (0 when G = 0).
  - FUND position with a gain: gain × tax_rate, rounded to cents.
  - OTHER position with a gain: gain × tax_rate × f. These are rounded together (each rounded down, the missing cents
    to the largest remainders) so they add up to their exact total rounded to cents.
  - Position with a loss (or no gain): 0. Totals are the sums of the rows.
- `offsettableLosses` = max(0, L − G): the *minusvalenze* left over, usable against future redditi diversi (for 4
  years). `lossTaxCredit` = offsettableLosses × 26%, rounded: an upper bound, since it is only usable against future
  gains on ETCs and shares, not on funds.
- Positions without a value (no quote or FX rate) have an unknown gain and are left out of L and G.
- Not tracked: losses already realized in past sales (the *zainetto fiscale*) and their 4-year carry-forward. The
  estimate only nets the open positions against each other.
- `tax_treatment` defaults from the asset class when an instrument is created without one (`COMMODITY` → `OTHER`,
  anything else → `FUND`); set it to `OTHER` for a share or certificate, `FUND` for a commodity fund.

## API

All under `/api`, user-scoped, errors as RFC 9457 problems. Money in responses is rounded to 2 decimals, prices to
4 (6 for prices under 1), quantities as stored (trailing zeros stripped), percentages as percent values with 2
decimals (`14.7` means 14.7%).

### marketdata
- `GET /instruments` → `InstrumentResponse[]`:
  `{id, isin, name, symbol, exchange, currency, assetClass, taxRate, taxTreatment, quote: {price, currency, previousClose, quotedAt, fetchedAt, source} | null}`.
  Starts a background refresh when quotes are stale (see "Refresh"), without waiting for it.
- `POST /instruments` `{isin, name, symbol?, exchange?, currency, assetClass, taxRate?, taxTreatment?}` → 201.
  `taxTreatment` (`FUND`|`OTHER`) defaults from the asset class (see "Estimated tax"); on `PUT`, null keeps it. ISIN must be a valid
  ISIN (12 chars, check digit); `symbol` may contain only letters, digits and `. ^ = _ -` (400 otherwise; send
  `null` for none); duplicate ISIN → 409. After commit the quote and the price history (justETF's, or Yahoo's with
  `yahoo`) are fetched in the background.
- `PUT /instruments/{id}` (same body) → 200; with a provider keyed by symbol, a new symbol drops the stored quote
  and daily prices (they belong to another listing) and fetches them again; `DELETE /instruments/{id}` → 204, 409 if trades use it.
- `POST /instruments/{id}/history` (no body) → 200 `{loaded, from, to}`: loads justETF's price history of the
  instrument now and waits for it (see "Price history"), even if it was loaded before. `loaded` = closes actually
  inserted (only days with no close get one), `from`/`to` = first and last date inserted (`null` when none). 404 for
  an unknown instrument, 409 when the configured provider takes no history from justETF (`yahoo`), 503 when justETF
  cannot be reached or market data is off. Any logged-in user (instruments are global).
- `GET /instruments/lookup?q=<ISIN or name>` → `[{symbol, name, exchange, type, currency}]` from the provider, every
  field nullable; blank or longer than 100 characters → 400; 503 if the provider is unreachable. With Deutsche Börse:
  an ISIN traded in the recent files gives one candidate `{symbol: null, name: null, exchange: "Xetra", type: null,
  currency: "EUR"}` (exchange `Xetra`, `Börse Frankfurt` or `Tradegate`, the first venue that has it); anything else
  → `[]`. With Yahoo: `symbol`, `name`, `exchange`, `type`, no currency.
- `POST /instruments/{id}/refresh` → fetches the quote now (synchronously), returns `InstrumentResponse`; 400 if the
  provider needs a symbol and the instrument has none; 503 if unreachable or the provider has no recent price. With
  Deutsche Börse, while a background refresh is reading files (a catch-up can take minutes) it answers within ~2 s with
  the latest trade already read, or 503 if there is none.

### investments
- `POST /trades` `{date, side, instrumentId, accountId, quantity, amount, fees?, taxes?, note?}` → 201
  `TradeResponse {id, transactionId, date, side, instrumentId, accountId, quantity, amount, fees, taxes, unitPrice, cashAmount, note}`
  (`cashAmount` is the absolute value of the cash posting).
- `GET /trades?instrumentId&accountId&from&to&page&size` → `PageResponse<TradeResponse>` (newest first).
- `GET|PUT|DELETE /trades/{id}`.
- `GET /holdings?includeClosed=false` →
  `{currency: "EUR", lastQuoteAt, refreshing, totals: {costBasis, marketValue, unrealizedGain, unrealizedGainPct, estimatedTax, netGain, dayChange, realizedGain, offsettableLosses, lossTaxCredit, unvaluedCostBasis, missingPrices}, positions: [{instrumentId, name, isin, symbol, assetClass, taxTreatment, quantity, averageCost, costBasis, quotePrice, quoteCurrency, quotedAt, price, marketValue, unrealizedGain, unrealizedGainPct, estimatedTax, netGain, dayChange, dayChangePct, realizedGain, realizedTaxes, weightPct}]}`.
  `refreshing` is true while a background quote refresh runs (this request may have started it: poll again shortly
  for the new prices). `price` is the quote converted to EUR. Totals sum only positions that have a value; `marketValue` total is null only
  if no position has one. `costBasis` is the cost of the positions with a value (so marketValue − costBasis =
  unrealizedGain); `unvaluedCostBasis` (0 when none) is the cost of the `missingPrices` open positions without a price
  or FX rate. `offsettableLosses` and `lossTaxCredit` are always present and ≥ 0 (see "Estimated tax").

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

`PriceProvider` (swappable; `maney.market-data.price-provider`, env `MANEY_PRICE_PROVIDER`, default
`google-finance`, or `deutsche-boerse`, or `yahoo`): `name()`, `key()` (`ISIN` or `SYMBOL`: what instruments are
looked up by), `Map<String, Quote> latest(Collection<PriceTarget> targets)` (`PriceTarget` = `{key, currency, symbol}`,
the instrument's own currency and its symbol, possibly null), `providesHistory()`, `historySource()` (`PROVIDER`,
or `HISTORY` for justETF's), `List<DailyClose> history(String key, LocalDate from)`,
`List<InstrumentCandidate> search(String query)`. `Quote` = `{key, price, currency, previousClose, quotedAt, source,
earlierCloses}`. An instrument without a key (no symbol, with Yahoo) is skipped. A key the provider has no price
for keeps its previous quote; one failing key never fails the whole refresh.

Saving is guarded: a quote or history is written only if the instrument still has the key it was fetched for (a
symbol changed meanwhile → nothing written), and a quote never replaces a newer one (`quoted_at`). The key guard reads
the instrument row `for share` and `PUT /instruments/{id}` locks it `for update`, so a save racing a symbol change
waits for it and then sees the new symbol. The quote's day row follows the quote; the closes of earlier days a
provider caught up on (`Quote.earlierCloses`) are stored first. `previousClose` missing from the provider → the last
stored daily close before the quote's day, only if it is in the quote's currency (else null: no day change across
currencies). Network calls never run inside a database transaction.

### Google Finance, then Deutsche Börse (default, by ISIN)

Decided 2026-12-12: Google Finance first, Deutsche Börse as automatic backup (`FallbackPriceProvider`, name
`google-finance`). Each refresh asks Google for every instrument whose symbol maps to a Google listing, then asks
Deutsche Börse, in one call, for every instrument Google did not answer (no or unmappable symbol, unknown listing,
HTTP or parse problem, Google down); Google wins when it answers. Lookup is Deutsche Börse's, history justETF's
(see "Price history"); Deutsche Börse's catch-up state counts only while it is still being asked.

- Google Finance has no API: `GoogleFinancePriceProvider` reads the public quote page
  `GET https://www.google.com/finance/quote/{TICKER}:{EXCHANGE}?hl=en` (robots.txt allows `/finance`; personal use).
  The page embeds `AF_initDataCallback({key: 'ds:2', hash: '…', data:<JSON>, sideChannel: {}})`; the JSON is parsed
  with Jackson and `data[0][0][0]` is the quote: `[mid, [ticker, exchange], name, type, currency, [price, change,
  changePct, …], null, previousClose, colour, country, id, [epochSeconds], timeZone, …]`. The listing must be the one
  asked for. `quotedAt` = `epochSeconds`, `previousClose` from the page, `source` = `GOOGLE:{EXCHANGE}`. `GBX` is
  pence (÷ 100, `GBP`); another unknown currency is refused. A listing Google does not know (seen for every ETR/FRA
  listing, and e.g. `CSPX:AMS`) has no `ds:2` block or `data:[[[null,[5]]]]`: no quote, and that listing is not asked
  again for an hour (remembered in memory per ticker; it goes straight to Deutsche Börse). Errors are never
  remembered this way: the next refresh asks again.
- Ticker from the instrument's Yahoo-style `symbol`: suffix → exchange `.AS` AMS, `.L` LON, `.DE` ETR, `.F` FRA,
  `.MI` BIT, `.PA` EPA, `.SW` SWX, `.BR` EBR, `.MC` BME, `.VI` VIE, `.LS` ELI, `.CO` CPH, `.ST` STO, `.HE` HEL,
  `.OL` OSL, `.IR` ISE (`IWDA.AS` → `IWDA:AMS`); a symbol already in Google's `TICKER:EXCHANGE` form is used as is;
  no suffix or an unknown one → not asked.
- Gentle: one request per listing per refresh, at least `request-spacing` (2 s) apart, 10 s connect/read timeouts, a
  desktop browser User-Agent, `Accept-Language: en`, gzip, pages ≤ 8 MB, redirects not followed (a consent redirect
  from an EU server is a 3xx: no quote, no consent cookie is sent).
- Failures never fail the refresh: a 3xx/4xx/5xx, a page without the expected data, or a listing mismatch → no
  quote for that instrument and a WARN at most hourly per ticker (an unknown listing is an INFO, also hourly). A
  network error stops asking Google for the rest of the refresh; HTTP 429/503 also leaves Google alone for 10
  minutes. In every case Deutsche Börse is asked for those instruments.

### Deutsche Börse (by ISIN; the fallback of `google-finance`)

Free delayed post-trade data (MiFIR transparency), no key, about 15 minutes late, from three venues' files: Xetra
(`DETR`), Börse Frankfurt (`DFRA`) and Tradegate (`DGAT`).

- Listing: `GET https://mfs.deutsche-boerse.com/api/{DETR|DFRA|DGAT}-posttrade`, served as `text/html` but JSON:
  `{"SourcePrefix":"DETR-posttrade", "SrcText", "DaysToKeepOnWebpage":"1", "FileCount":"2257",
  "GenerationDatetime":"2026-12-10 15:48:49.418 UTC", "CurrentFiles":["DETR-posttrade-2026-12-10T15_34.json.gz", …]}`,
  newest first, one file per minute (UTC) for about two days (~95 KB), plus one file per completed day with all its
  trades (`DETR-posttrade-daily-2026-12-09.json.gz`: 14.9 MB for that Xetra day).
- File: `GET /api/download/{name}` → 301 to a signed Google Cloud Storage URL valid for a few seconds (followed at
  once, one retry) → gzip of newline-delimited JSON, one trade per line (~40 KB gzipped for a busy Xetra minute,
  ~160 KB / 3500 trades for the closing auction; an empty minute is a 20-byte empty gzip):
  `{"messageId", "rts":1, "tradingDateAndTime":"2026-12-10T15:34:26.474101716Z", "instrumentIdentificationCode":"IE00B4L5Y983",
  "price":127.29, "priceCurrency":"EUR", "priceNotation":"MONE", "quantity":1, "venueOfExecution":"XETA",
  "publicationDateAndTime", "venueOfPublication":"XCEF", "transactionIdentificationCode", "flags":"ALGO",
  "tradingSystem":"CLOB"}` (optional: `retail`, `notionalCurrency`, `notionalAmount`). Seen venues of execution:
  `XETA/XETB/XEMA/XETS` (DETR files), `FRAA/FRAB/FRAS` (DFRA), `XGAT/XGRM` (DGAT); `priceNotation` `MONE`, a few
  `PERC` (bonds); currencies EUR and some USD; `flags` only `ALGO`, `ALGO,RFPT` or absent.
- Trading hours seen in the files (Europe/Berlin, weekdays): Xetra 08:00–22:00 (continuous trading and the 17:30–17:35
  closing auction on XETA/XETB, then after-hours trades until 22:00), Frankfurt 08:00–22:00, Tradegate from 07:30
  (its published hours run until 23:00). Files outside these hours (with 5 minutes' margin; Tradegate until 23:05) are never
  downloaded. Holidays are not known: their files are read and empty.
- **Last price**: every trade in the three venues' files counts, after-hours ones included: the quote is the most
  recent trade across venues by `tradingDateAndTime` (trades in the same minute: Xetra, then Frankfurt, then
  Tradegate), in the instrument's currency when it traded in it that day (else the most recent in any currency).
  `quotedAt` = trade time; `source` from `venueOfExecution`: `XETA/XETB/XEMA/XETS` → `XETR`, `FRAA/FRAB/FRAS` →
  `XFRA`, `XGAT/XGRM` → `XGAT`, another MIC as is. Only `priceNotation` `MONE` (a price per unit), valid ISINs, known
  currencies, positive prices, and no MiFIR flag `CANC`, `AMND`, `DUPL`, `NPFT`, `TNCP`, `BENC`, `NLIQ`, `OILQ`,
  `PRIC` (cancellations, amendments, duplicates, trades that form no price).
- Catch-up: per venue and ISIN it remembers (in memory) up to which file it has read and the ISIN's latest trades,
  and the files read since (only the trades of the ISINs asked for). For each day after that position, the
  trading-hours minute files are read backwards from the newest until the ISIN has a trade in its currency that day
  (or any venue already has one in a later minute); a completed earlier day (one with a daily file) is read from its
  daily file instead, one download for all ISINs. The last trade of each earlier day is stored as its close
  (`Quote.earlierCloses`). When an ISIN has nothing left to read at a venue, its position moves to the newest file.
  A new ISIN is looked up in files already read too. An ISIN without a trade keeps its previous quote.
- **Politeness** (the site answered 429 after about 40 requests in a minute or two): each refresh downloads at most
  `max-downloads-per-refresh` files (12) in total, newest first across venues (the newest day's minutes, so the latest
  price, before earlier days' daily files), each request at least `request-spacing` (5 s since 2026-12-15, 2 s before)
  after the previous one (every download is two requests, the listing's link and the signed redirect, so a refresh
  stays near 12 requests a minute). Exception: an ISIN with no known trade at all (just added) reads the newest daily
  file first, so a fund that trades rarely shows its last close after one download instead of after the many minute
  files back to its last trade (found on 2026-12-15: a sector ETF added at 10:56 got no price for minutes);
  the next refresh continues where this one stopped, so a long gap (e.g. an evening after a morning refresh: up to
  several hundred minutes back to the closing auction) completes over a few refreshes while the app is open. After a
  restart the first refreshes read back over the two days the listing keeps. HTTP 429 with `Retry-After` ≤ 5 s is
  retried once after that pause; otherwise, or on a second 429, that venue is stopped for this refresh and skipped
  (refreshes and lookups) until `Retry-After`, at least a minute, has passed.
- A file that cannot be read (corrupt or truncated gzip, minute file over 20 MB gzipped or unzipped, daily file over
  40 MB gzipped or 1 GB unzipped, a line over 64 KB) is logged and counts as read with no trades; an unreadable daily
  file is replaced by that day's minute files. A network error stops that venue for this refresh; what it read is
  kept.
- No history of its own (justETF's is used, see "Price history"), no previous close (taken from
  stored daily closes in the same currency), no name search: lookup answers from the trades already known or the
  newest 3 trading-hours files of each venue, by ISIN only (see the API), without waiting for a running refresh.
- Limits: 10 s connect / 30 s read timeouts, listing ≤ 5 MB, a generic User-Agent naming the app. Daily files are
  filtered by ISIN before parsing and only the tracked ISINs' trades are kept. One refresh reads files at a time
  (up to ~35 s with the defaults); a caller that cannot start within 2 s gets what is already known.

### Yahoo (optional, by symbol)

Chart API `https://query1.finance.yahoo.com/v8/finance/chart/{symbol}` (quote from `meta`, history with
`interval=1d`), search API `https://query1.finance.yahoo.com/v1/finance/search`; symbols and queries URL-encoded.
Browser-like User-Agent, 10 s timeouts. Quotes in `GBp`/`GBX` are pence: divide by 100, currency `GBP`; other minor
units (`ZAc`, `ILA`) and unknown currencies are refused (logged, skipped). Yahoo now often answers 429 to clients
without its cookie and crumb, which this app does not emulate.

`FxRateProvider`: ECB `eurofxref-daily.xml`, `eurofxref-hist-90d.xml`, `eurofxref-hist.xml`.

### Price history (justETF, by ISIN)

Since 2026-12-15 the ISIN providers (`google-finance`, `deutsche-boerse`) take each instrument's daily closes from
`history-from` (2024-01-01) from justETF (`JustEtfHistoryPriceProvider` around the live provider, client
`JustEtfPriceHistory`); Yahoo keeps its own history.
- `GET https://www.justetf.com/api/etfs/{ISIN}/performance-chart?locale=en&currency=EUR&valuesType=MARKET_VALUE&reduceData=false&includeDividends=false&dateFrom={history-from}`:
  JSON, no key (robots.txt allows `/api`), `{"series":[{"date":"2024-01-01","value":{"raw":22.28,…}},…]}`, one point
  per calendar day up to yesterday (weekends and holidays repeat the previous value). Checked on 2026-12-15: all of
  the owner's ISINs are covered (gold ETC and bond funds included), and the values match Xetra's closing auction
  within about 0.2%.
- Kept: weekdays only (a holiday keeps the repeated value, which is the previous close anyway), from `history-from`,
  before today in `market-zone` (today follows the live quote), currency always `EUR` (asked for). A repeated date
  keeps its last value.
- 404 or an empty series: no history (the fund is not covered), the instrument is still marked loaded. Network
  errors, 403/429/5xx and unreadable answers fail the load: the instrument stays pending and the hourly retry (on
  demand or scheduled) tries again.
- The request goes through `ExposurePageFetcher` as a data request of the justETF exposure source (which accepts
  only this URL, rebuilt from constants and the ISIN): the same 10 s timeouts, 8 MB cap and `request-spacing`, one
  pace shared with the justETF fund pages, so justETF never sees two Maney requests closer than 5 s.
- Stored as `HISTORY` closes, **only on days with no close** (`insert … on conflict do nothing`): a `PROVIDER`,
  `MANUAL` or `SHEET` close is never replaced. The live provider replaces a `HISTORY` close of the same day (and
  turns it into `PROVIDER`), and price imports (`MANUAL`, with or without `overwrite`) and the sheet's month ends
  replace it too. Valuations use `HISTORY` closes like any other close.
- **New instruments** load it in the background after creation (the existing backfill). **Instruments that existed
  before** do not: `V18__justetf_price_history.sql` set `history_loaded_at` on all of them, because the owner wants
  to start each one by hand (decided 2026-12-15) with `POST /instruments/{id}/history`, which loads synchronously
  through the same lock as the backfill, also on an instrument already loaded (only missing days are added).

### Refresh (on demand, plus an hourly scheduled run)

While the app is open, prices refresh about once a minute. Besides that, a **scheduled run** every hour of market
hours on weekdays keeps prices and each day's close current even if nobody opens the app (see below). With `maney.market-data.enabled=false`
(tests) no provider exists, no scheduler is enabled and no outbound call is ever made.
- Serving `GET /holdings` or `GET /instruments` starts **one** background refresh when the newest fetched quote is
  older than `refresh-interval` (60 s) while the market is open (`market-open`–`market-close`, weekdays, in
  `market-zone`, default 08:00–22:00 Europe/Rome; holidays are not known), or older than an hour when it is closed.
  Single flight, never blocks the request; a refresh that got nothing is not retried before the same interval. While
  the price provider is catching up (Deutsche Börse used its download budget with files left to read), the next
  refresh is due after `refresh-interval` whatever the hour, so a catch-up continues while the app is open.
- The refresh loads all quotes, then FX rates when stale (expected: today's after 16:30 Europe/Rome on weekdays, else
  the previous weekday's; full history from `history-from` when the table is empty, else from the day after the
  latest stored rate, using the smallest ECB feed that covers it; at most one attempt an hour), then retries pending
  price histories (at most hourly).
- Creating an instrument, or giving it a new symbol with a symbol-keyed provider, queues (after commit) a refresh of
  all quotes and a history backfill from `history-from` (2024-01-01); requests arriving while one is queued share it,
  so an import creating many instruments causes one refresh and one backfill run. A backfill sets `history_loaded_at`; a failed one
  stays pending for the hourly retry.
- Everything runs on one dedicated thread, so refreshes never overlap and backfills run one at a time.
- `POST /instruments/{id}/refresh` stays the manual, synchronous refresh of one instrument.
- **Scheduled run** (`ScheduledRefreshJob`, since 2026-12-15, when the app moved to an always-on home server):
  `maney.market-data.refresh-cron` (default `0 30 8-22 * * MON-FRI`: every hour from 08:30 to 22:30), evaluated in
  `market-zone`; `-` turns it off. The owner first asked for one run after the close, then for hourly runs, with
  `request-spacing` raised from 2 s to 5 s so the sites see one request every 5 seconds at most.
  On a trading day (`MarketCalendar`: weekdays, holidays not known) it queues one run on the refresher's worker
  thread, so it never overlaps an on-demand refresh and the scheduler thread does no network I/O. The run, each step's
  failure logged without stopping the next: all quotes (each stored as that day's close so far; the 22:30 run, after
  the close, leaves the final one, so the portfolio history is not `estimated` for days nobody opened the app), FX rates if stale, pending price histories, then the fund
  breakdowns that are due (docs/exposure-sources.md). One INFO line says what it did.
- **Catch-up at startup**: when the application is ready, if the most recent scheduled moment on a trading day that is
  already past (e.g. on Saturday, Friday 22:30) has no quote fetched at or after it, the run happens once, so a
  server that was off still catches up, including that day's close.

## Frontend
- "Investimenti" page: holdings table and totals, refreshed every 60 s while the page is visible; quote age shown.
- Trade form (buy/sell): instrument, cash account, date, quantity, amount, fees, taxes (sell only), note; shows the
  derived unit price.
- Instruments page: list with latest quote, add by ISIN using lookup, edit symbol/tax rate, refresh now. The
  symbol is optional with the default provider.
- Import page: second section for "Log Transazioni" with a cash-account picker.

## Clarifications (agreed during the build)
- `newInstruments` in the trade import report is a list of instrument names (strings), like `newAccounts`.
- Holdings: `averageCost` is null for closed positions; `costBasis` and `realizedGain` are never null (0 when closed),
  per position and in the totals. `lastQuoteAt` is null when no position has a quote. Totals have no `dayChangePct`.
- Lookup candidates: every field (`symbol`, `name`, `exchange`, `type`, `currency`) may be null; Deutsche Börse
  candidates have no symbol and no name, Yahoo candidates no currency.
- Trade dates cannot be in the future (400), in the API and in the import.
- Decimal values travel as JSON numbers.
- Holdings: `totals.realizedGain` includes fully closed positions even with `includeClosed=false`; the other totals sum
  the listed positions.
- Trades on the same date apply in entry order (by id): a sell entered before the buy of the same day is an oversell.

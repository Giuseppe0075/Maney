# Shared instruments

Branch `feature/shared-instruments`. Instruments are shared reference data, one row per ISIN, and only the server writes
them. A user adds an instrument to their own list by ISIN and decides only how it is taxed for them. This replaces the
global catalog that every user could edit (docs/phase-3-investments.md) and the manual breakdown weights and issuer
links (docs/exposure-sources.md, docs/phase-7-analysis.md).

## Data (V21)

- `instrument` stays one row per ISIN: name, symbol, exchange, currency, asset class, quotes, daily closes, history and
  breakdowns. `tax_rate` and `tax_treatment` move to the user's link. New columns:
  - `product_type` (`ETF`, `ETC`, `ETN`, `STOCK`, `OTHER`, null = unknown): what the resolver found;
  - `listing_resolved_at`: when the server last resolved the name and listing from the ISIN; null = to resolve.
- `user_instrument` (`user_id`, `instrument_id`, `tax_rate` 0..1 with 4 decimals, `tax_treatment` `FUND`/`OTHER`,
  `created_at`; unique per user and instrument; deleted with the user). It is the user's list.
- Backfill: one link per user and instrument the user has trades in, with the instrument's old tax settings; one per
  allocation target on an instrument (so a target does not point outside the user's list); an instrument nobody
  trades gets a link for every user (it was in everybody's catalog).
- Daily closes with source `SHEET` (written by a user's "Storico Patrimonio" import, value / quantity) are deleted and
  the source is no longer allowed: shared prices come only from the server's sources, and justETF's history (which
  only fills days with no close) refills those month ends.
- After the backfill every instrument has `listing_resolved_at` and `history_loaded_at` null, so the server resolves
  them all again and loads their history; instruments with typed weights are marked to have their breakdowns read
  again.

## API

All paths below are under `/api`, all user-scoped: an instrument not in the user's list is 404 everywhere (list,
change, removal, exposure, trades, holdings, reports, allocation targets).

- `GET /instruments` → the user's instruments by name, `InstrumentResponse`:
  `id, isin, name, symbol?, exchange?, currency, assetClass, productType?, taxRate, taxTreatment, pending, quote?,
  exposureSource?`. `taxRate`/`taxTreatment` come from the user's link. `pending` is true while the server has not
  resolved the listing yet, or has not loaded the history of an instrument its provider prices.
- `POST /instruments` `{isin, taxRate?, taxTreatment?}` → 201 `InstrumentResponse`.
  - `isin` is required and must be a valid ISIN (`@ValidIsin`, case-insensitive); `taxRate` 0..1, at most 4
    decimals, default `0.26`; `taxTreatment` `FUND`/`OTHER`, default from the product (below).
  - An instrument Maney already has is only linked: nothing is resolved again and its data is untouched.
  - A new ISIN is resolved now (synchronously, outside any transaction), saved, and linked; its quote, history and
    breakdowns load in the background after the commit.
  - 409 `DUPLICATE_ISIN` if it is already in the user's list; 404 `INSTRUMENT_NOT_FOUND` if no source knows the ISIN;
    503 `MARKET_DATA_UNAVAILABLE` if the sources cannot be reached (or market data is off) for a new ISIN.
- `GET /instruments/search?ticker=…` → 200 `[{isin, name, kind, ticker, inList}]`: the shares and funds whose
  ticker is the one typed, to add one by its ISIN (see "Shares and tickers"). 400 for something that is no ticker
  (a letter or digit, then up to 19 letters, digits, `.`, `^`, `-`; case ignored); 503 `MARKET_DATA_UNAVAILABLE` if the
  search cannot be reached or market data is off.
- `PUT /instruments/{id}` `{taxRate, taxTreatment}` (both required) → 200 `InstrumentResponse`; changes the link only.
- `DELETE /instruments/{id}` → 204; removes the instrument from the user's list (the shared row and its data stay),
  and the user's allocation target on it in the same transaction. 409 `INSTRUMENT_IN_USE` if the user has trades in
  it. It takes the same per-user, per-instrument advisory lock as trade changes, so a concurrent buy is either
  counted or finds the instrument gone.
- `GET /instruments/{id}/exposure` → 200 `ExposureResponse`, read-only.

Removed: `GET /instruments/lookup`, `POST /instruments/{id}/refresh`, `POST /instruments/{id}/history`,
`PUT /instruments/{id}/exposure`, `PUT`/`DELETE /instruments/{id}/exposure-source`,
`POST /instruments/{id}/exposure-source/refresh`, and `POST /import/prices` (the price-close CSV import). The
"Storico Patrimonio" import (`POST /import/sheet/net-worth`) stays for the user's own monthly reference figures
(liquidity, investments, invested, total) and the liquidity comparison; it no longer writes daily closes, and V21
deletes the `SHEET` closes it wrote before (`PriceSource.SHEET` is gone, see "Data"). Error codes removed with them:
`EXPOSURE_SOURCE_URL`, `EXPOSURE_ISIN_MISMATCH`, `EXPOSURE_FETCH`, `EXPOSURE_LINKED`.

## Resolution

`IsinResolver` (`JustEtfIsinResolver`) turns an ISIN into a name, product type, asset class and listing:

1. justETF's profile page (`/en/etf-profile.html?isin=…`), read through the same paced fetcher as the breakdowns.
   The name is the page header; `ETF`/`ETC` from "Legal structure"; the asset class from "Investment focus" (equity
   and real estate → `EQUITY`, bonds → `BOND`, commodities and precious metals → `COMMODITY`, money market →
   `MONEY_MARKET`, else `OTHER`). The listings table gives venue (MIC), trade currency and ticker.
2. The listing, in this order: Xetra in EUR, Borsa Italiana in EUR, Euronext Amsterdam in EUR, Euronext Paris in EUR,
   any other EUR listing Google Finance knows, else the first listing Google knows (GBX is priced in GBP), else none:
   Deutsche Börse prices it by ISIN, in EUR. The symbol is the Yahoo-style `TICKER.SUFFIX` the price providers use
   (`VGLA.DE`, `VALL.MI`, …).
3. An ISIN justETF does not know (justETF redirects to its search) is looked up with the price provider's search
   (a share, say): a EUR venue first, Yahoo's `EQUITY` is a `STOCK` (asset class `EQUITY`); any other type, or none
   (Deutsche Börse), leaves product and asset class unknown. The name is the first hit's that has one. onvista's
   search (below) fills what the provider does not say: the name and, for a share, `STOCK` and `EQUITY`. Known only to
   onvista, the listing is left unknown (priced by ISIN). No hit in either is "not found"; onvista unreachable is
   "unavailable".
4. justETF unreachable, blocked, or answering a page about another ISIN is "unavailable": nothing is saved.
5. Unknown is never a value: an "Investment focus" or legal structure Maney does not recognise is unknown (null), and
   a page with no listing rows at all says nothing about the listing. A new instrument falls back to its ISIN as name,
   asset class `OTHER` and currency EUR; an existing one keeps what it has (see the job below).

Default tax treatment (`TaxTreatment.defaultFor`): only `ETF` is `FUND`; `ETC`, `ETN`, `STOCK` and `OTHER` products
are `OTHER`; an unknown product goes by its asset class (`COMMODITY` and `OTHER` → `OTHER`, else `FUND`). So an
instrument known only by its listing (search or Deutsche Börse) defaults to `OTHER`: it is no UCITS fund justETF
knows.

### Shares and tickers

Shares are added like ETFs; the add field takes a ticker as well as an ISIN. A ticker is looked up with onvista's public
search (`api.onvista.de/api/v1/instruments/query`, no key; `SecuritySearch`, `OnvistaSecuritySearch`): its shares
(`STOCK`) and funds (`FUND`) with a valid ISIN whose home-market ticker (`AAPL`) or German one (`APC`) is the one
typed, home-ticker matches first, at most 5. The app adds the only match straight away and lists several to pick from
(`inList` marks the ones already in the user's list); the pick is then added by ISIN as above. A share's prices come
like any ISIN justETF has no fund profile of: live from Deutsche Börse by ISIN, in EUR, and daily history from
justETF's chart, which has shares too. Shares get no country or sector breakdown.

### The resolution job

`InstrumentResolutionService.resolvePending()` runs first in the scheduled market-data job, and once at startup when
something is pending. With the job off (`maney.market-data.refresh-cron=-`) but market data on, the startup run still
resolves the pending instruments and loads missing histories. For every instrument with `listing_resolved_at` null:

- resolved → name, product type and asset class updated where the source knows them (unknown never overwrites a
  stored value; a new asset class reads the breakdowns again); the listing replaced only when the source gives one. A new symbol drops the latest quote and the intraday quotes of the old listing
  and queues a price refresh; daily closes carry their currency and stay. With a provider keyed by symbol (Yahoo) the
  provider's closes are dropped and the history reloaded, as before;
- not found → marked resolved, keeping what it has (not asked again every hour);
- unavailable or any failure → left pending and retried on the next run.

## History and breakdowns

- History: every instrument with `history_loaded_at` null gets its history loaded by itself (after creation, at
  startup and on the scheduled run). justETF's history only fills days that have no close, so loading again after V21
  is harmless.
- Breakdowns are automatic only: the server reads justETF by ISIN for equity and bond funds, and keeps reading issuer
  pages already linked before this change (nobody can link a new one). Manual weights are no longer accepted. Weights
  typed before stay, per dimension, until an automatic read gives that dimension (`countriesOrigin`/`sectorsOrigin`
  stay `TYPED` meanwhile); typed sectors of a non-equity fund are dropped at the next read, as only countries are used
  for those.

## Trades, holdings, reports

- `POST`/`PUT /trades` and the trade import need the instrument in the user's list (404 otherwise).
- Holdings, performance, analysis and the net worth estimate their tax with the user's own rate and treatment.
- Allocation targets accept only the user's instruments (`UNKNOWN_INSTRUMENT` otherwise) and the allocation page lists
  only them.
- Sheet trade import (`POST /import/sheet/trades`): each instrument is found by its ISIN alone, as when adding one by
  hand. A new ISIN is resolved and saved before the import's transaction (it is shared, so it stays even after a dry
  run); the link is made inside the transaction with the sheet's "Tassazione" as tax rate, and rolled back on a dry
  run. The sheet's ticker, currency and asset columns no longer set anything. An ISIN no source knows, or one that
  cannot be looked up now, is an error that blocks the import.

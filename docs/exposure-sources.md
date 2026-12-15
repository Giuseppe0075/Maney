# Automatic ETF breakdowns from the issuer's page

> **Changed by docs/shared-instruments.md (V21):** users can no longer link an issuer page, type weights, or refresh a
> fund by hand: `PUT`/`DELETE /instruments/{id}/exposure-source`, `POST /instruments/{id}/exposure-source/refresh` and
> `PUT /instruments/{id}/exposure` are gone, with the error codes `EXPOSURE_SOURCE_URL`, `EXPOSURE_ISIN_MISMATCH`,
> `EXPOSURE_FETCH` and `EXPOSURE_LINKED`. Pages linked before keep being read by the background runs, justETF by ISIN
> covers the rest, and weights typed before stay per dimension until an automatic read replaces them. The parts below
> about linking, typing and "Aggiorna ora" describe the earlier behaviour.

The country and sector weights of Phase 7 (`instrument_exposure`) are typed by hand, and nobody will keep doing that.
The owner chose to have them read from the issuer's own product page instead. Each fund's iShares, Vanguard or Invesco page (or its justETF
profile, for other issuers) can be pasted once, and Maney keeps the weights fresh; justETF fills what the issuer's page
doesn't publish. Since 2026-12-15 no link is needed at all: an equity or bond fund without one gets its countries (and
sectors, for equity) from justETF by its ISIN ("Automatic justETF by ISIN" below); the issuer link stays an optional,
more precise upgrade. Exposures belong to the instrument, which is global, so one link serves both users.

Branch `feature/exposure-sources`, stacked on `feature/dashboard-widgets` (PR #31). Reviewed by the code-reviewer agent
before implementation; every finding is folded in below.

## Terms of use (read on 2026-12-14)

- **robots.txt**: both sites allow these pages.
- **Vanguard UK**: the licence is "to use, view, store, bookmark, download … solely for your personal, informational
  and non-commercial use". Among the ways of overburdening the site that it forbids, it lists "devices or software
  that provide repeated automated access".
- **iShares UK**: no commercial use, and no copying, reproducing or redistributing its content. It says nothing about
  robots.
- Maney's use:
  - two people, personal and non-commercial;
  - nothing republished;
  - a handful of requests a month: each linked fund at most once every 30 days, plus explicit clicks.
- **Invesco UK** (added later on 2026-12-14): you may download sections of the site "for personal use and information
  purposes only"; reproducing it or using it for any public or commercial purpose needs written permission. Nothing
  about automated access. Its robots.txt allows the product pages and does not mention the API.
- **justETF** (added later on 2026-12-14): its robots.txt allows `/` and disallows only `/servlet/`, `/link/` and the
  Wicket requests of search and watchlist pages, not the profile's. Its general terms have no clause on automated
  access; they forbid scripts that interfere with the site's operation (3.3), and the content is for personal
  information. Maney asks for a profile to fill a gap, when it is the linked page, or (since 2026-12-15) for every
  unlinked equity or bond fund by its ISIN: at most once every 30 days per fund (a day after a failure), plus explicit
  clicks, with at most three requests each, spaced by `request-spacing`.
- **Decision (2026-12-14):** the owner accepted these terms for this personal, low-volume use, as for Google Finance.
  The owner asked for Invesco on the same day, then for justETF: "in general use also different websites to get
  data. For example we can get them from justETF".

## Sources (measured on 2026-12-14)

### iShares

- **Page**: the English site only, `https://www.ishares.com/{site}/{audience}/en/products/{id}/{slug}` (the audience may be hyphenated, e.g.
  `/it/investitori-privati/en/products/…`), e.g.
  `/uk/individual/en/products/251882/ishares-core-msci-world-ucits-etf`. Localized pages (`/it/…/prodotti/…`) have
  translated sector names and no sector codes, so they are refused with a clear 400 that asks for the English page.
  The slug is required: without it Akamai answers 403.
- **Data**: the JSON in the entity-escaped `componentprops="…"` attribute of the element with
  `data-componentname="exposureBreakdowns"`.
  - Countries: `containersByNameMap.geography.subContainersByNameMap.countries.dataPointsByNameMap.{code,type,fund,asOf}.value`.
    `code` is ISO-2 plus `CASHD_C`/`OTHR`.
  - Sectors: `containersByNameMap.sector.dataPointsByNameMap.{type,fund,asOf}.value`, GICS names in English.
  - `asOf` is an int in `yyyyMMdd` form.
  - Use `fund`, never `net`.
- **ISIN**: `ISIN: IE00…`, which appears once on the page.

### Vanguard

- **Page**: `https://www.vanguard.co.uk/{professional|personal}/product/etf/{equity|bond}/{portId}/{slug}`.
- **Sectors**: `<script id="serverApp-state" type="application/json">` holds an object keyed by request hash. Scan
  every entry for `b.data.funds[*].sectorDiversification[{sectorCode, sectorName, fundPercent, date}]`.
  - Map by **`sectorCode`** (ICB industries), not by name: 10 Technology, 15 Telecommunications, 20 Health Care,
    30 Financials, 35 Real Estate, 40 Consumer Discretionary, 45 Consumer Staples, 50 Industrials, 55 Basic Materials,
    60 Energy, 65 Utilities.
  - `32201` ("Other") is skipped.
- **Countries**: the server-rendered table. Rows are matched by `<th … scope="row">name</th>`, then region, then the
  numeric `%` cell. Never match on the `_ngcontent-…` attributes, which change with every build. The table shows the
  top 15 countries, "As at <date>".
- **ISIN**: `<meta name="isin" content="…">`.

### Invesco

- **Page**: the English sites, `https://www.invesco.com/{site}/en/financial-products/etfs/{slug}.html`, e.g.
  `/uk/en/financial-products/etfs/invesco-ftse-all-world-ucits-etf-acc.html`. Stored as product `{site}` (`uk`) and the
  slug. Translated sites (`/it/it/…`) are refused like iShares' localized pages.
- **The site refuses a browser User-Agent from a client that is not a browser** (HTTP 406 from its CDN), and serves
  a plain client. So Invesco requests carry Maney's own name (`Maney (personal portfolio tracker)`) and `Accept: */*`,
  instead of pretending to be Chrome.
- **Page data**: `data-model-json="…"` on `#spa-root` is the page's whole content as entity-escaped JSON.
  - `pageProps.productMetadata.{isin, locale}` (`IE000716YHJ7`, `en_GB`).
  - The charts are objects anywhere in the tree with `pieChartVariation: "weightedHoldings"`,
    `pieChartSubVariation: "fund"` and `breakdown: "country"` or `"sector"` (the `index` ones are hidden and not
    read). Their `pieChartApiUrl` template carries `productCode`, `replicationMethod` and `assetType`.
- **Weights**: the page loads them from Invesco's API, and Maney does the same, one request per chart, countries
  first:
  `https://dng-api.invesco.com/cache/v1/accounts/{locale}/shareclasses/{isin}/weightedHoldings/fund?idType=isin&breakdown={country|sector}&productCode=ETF&replicationMethod=Physical&assetType=Equity`.
  - The answer: `{"isin", "effectiveDate": "2026-12-11", "holdingWeights": [{"name": "UnitedStates", "value": 62.83}, …]}`.
  - Names are camel case, so they are split into words before mapping (`SouthKorea` → "South Korea",
    `informationTechnology` → GICS "information technology").
  - Invesco lists the top 9 countries plus "Other" (about 14% for FTSE All-World). "Other" is skipped, so that share
    stays unclassified. Sectors are GICS; "other" is skipped too.
  - An answer about another ISIN fails its dimension.
- A page with neither chart (the physical gold ETC) makes no API request and fails with "no country or sector
  weights", like any page without data.
- Three requests per refresh, all through the fetcher's pacing.

### justETF

- **Page**: `https://www.justetf.com/{lang}/etf-profile.html?isin={ISIN}`, in any language. The ISIN is the only part
  stored (`product`, with the constant slug `etf-profile`); the server always reads the English profile. The ISIN
  check uses the page's `<link rel="canonical">`.
- **Rows**: `data-testid="tl_etf-holdings_{countries|sectors}_value_name"` and `…_value_percentage`; the date is
  `tl_etf-holdings_reference-date` ("As of 30/10/2026", dd/MM/yyyy).
- **"Show more"**: the page shows the top 4 rows plus "Other". When a list has more, the page carries a Wicket link
  (`?0-1.0-holdingsSection-sectors-loadMoreSectors&isin=…&_wicket=1`). It answers an `<ajax-response>` with the
  whole table, but only within the session that served the page. So the fetcher keeps the page's cookies
  (`ExposureSource.keepsSession`, justETF only), sends them back to the same host only with these data requests, and
  adds the headers the page's own script sends (`Wicket-Ajax`, `Wicket-Ajax-BaseURL`, `X-Requested-With`).
- **Countries**: CSPX gives US 97.33 %, Ireland 1.21 % and "Other" (skipped); EIMI lists all its countries via
  "Show more".
- **Sectors** use justETF's own classification. They are mapped to the nearest GICS sector, so they are approximate
  and the editor says so:
  - Technology → Information Technology; Finance → Financials; Healthcare → Health Care
  - Consumer Non-Cyclicals → Consumer Staples; Consumer Cyclicals and Consumer Services → Consumer Discretionary
  - Industrials and Business Services → Industrials; Non-Energy Materials → Materials
  - Telecommunication → Communication Services; Energy, Utilities, Real Estate as named
  - "Non-Corporate", "Other" and "Cash" are skipped.
- Requests carry Maney's own name, like Invesco's.

## Gaps: what the linked page doesn't publish

The iShares page of CSPX has sectors but no countries, so CSPX had no country breakdown. Now each list of an
instrument has an **origin** (`exposure_country_origin`, `exposure_sector_origin`, V15): `PAGE`, `JUSTETF` or `TYPED`,
null when the list is empty. On every read of a linked page, per list:
1. the page's weights when it has them (`PAGE`): the issuer always wins;
2. else typed weights, if any, are kept (`TYPED`);
3. else, when the same page published that list before (`PAGE`), the read fails as before ("The page no longer has
   … weights"): justETF is not even asked, so a broken page shows instead of being papered over;
4. else justETF's weights for the same ISIN (`JUSTETF`). justETF is asked only when a used list is missing (countries,
   or sectors of an equity fund), not typed and not case 3, and never when the linked page is justETF's own;
5. else, when justETF can't be read now, what it gave before stays (`JUSTETF`); the read still succeeds;
6. else the list is empty.

A page with no usable weights at all is still refused, unless justETF filled a list (a bond page without a country
table then works). justETF only fills: its failures never fail a read. When a used list stays empty because justETF
failed (not because it doesn't cover the fund: a 404 or a profile without weights is no failure), the read records
`exposure_fetch_error` ("justETF could not fill the countries (…)"), shown as the link's warning.

**Retry**: a link whose last attempt failed or left such a gap is read again by the background run after **1 day**
(`RETRY_AFTER`), not 30; at most one attempt a day per fund while it keeps failing.

The editor shows each list's origin and, for justETF's, a link to the profile.

**Typing while linked**: `PUT /exposure` takes each list as optional (missing = unchanged). While linked, a list whose
origin is `PAGE` gets 409 `EXPOSURE_LINKED`; another one is saved as `TYPED` and kept across refreshes, until the page
starts publishing that list. Sending an empty list clears it ("Use automatic data") and clears `exposure_fetched_at`,
so the next read fills it from justETF; the editor also tries "refresh now" at once, and says when that failed or
must wait for the next update. Unlinking turns every list into
`TYPED`. Linking over typed weights replaces only the lists the new page publishes.

Backfill (V15): lists with rows on linked instruments became `PAGE`, on unlinked ones `TYPED`.

### Funds that need no link

- **Equity and bond funds** without a link are read from justETF by ISIN (next section).
- **Bond funds** keep their `ASSET_CLASS_BOND` sector slice: issuer sectors are ignored when `assetClass != EQUITY`.
  Only their countries are read, from the linked page or from justETF.
- **Gold ETCs** (and every other asset class: commodity, money market, other) need no link and are never read from
  justETF.

## Automatic justETF by ISIN

Decision (2026-12-15): the app runs on an always-on home server, and the owner wants breakdowns without pasting
links. Every instrument **without a link** whose asset class is **EQUITY or BOND** gets its lists from justETF's
profile of its ISIN (`https://www.justetf.com/en/etf-profile.html?isin={ISIN}`, read as in "justETF" above). Other
asset classes are never fetched. No new column: the existing origins, `exposure_fetched_at`, `exposure_as_of` and
`exposure_fetch_error` carry it.

Per list (countries always; sectors for equity funds only, as for linked pages):
1. a `TYPED` list is never touched;
2. otherwise justETF's weights (origin `JUSTETF`), normalized and validated like a fallback;
3. otherwise, when justETF has none now (cannot be read, no longer covers the fund, or has no weights for that list),
   what it gave before stays (`JUSTETF`);
4. otherwise the list stays empty. A bond fund's former `JUSTETF` sectors (from when it was an equity fund) are
   dropped.

- **Not covered**: a 404 or a profile without weights is not a failure. The attempt is recorded
  (`exposure_fetched_at`), no error, and justETF is asked again after 30 days.
- **Failure**: justETF unreachable, blocked, busy, or a profile about another ISIN records `exposure_fetch_error`
  with the attempt, in the same short transaction; the lists stay. A read that succeeds but leaves a used list empty
  because of a problem in it (an unmapped label) records "justETF could not fill the countries (…)". A success clears
  the error.
- **Cadence**: as links: at most once every 30 days per instrument (`STALE_AFTER`), one day after a failed attempt
  (`RETRY_AFTER`). Instruments whose used lists are all typed are not read at all.
- **Triggers**: the same background run as stale links (when the instrument list or the exposure report is served),
  the hourly scheduled run (`ScheduledRefreshJob`, docs/phase-3-investments.md), and once soon after an equity or bond fund is
  created (`InstrumentExposureNeededEvent`, after commit). All run on `MarketDataRefresher`'s worker thread, with the
  page fetcher's request spacing.
- **Changing the asset class** clears `exposure_fetched_at` (linked or not), so the next run reads the right lists.
- **"Aggiorna ora"** (`POST /instruments/{id}/exposure-source/refresh`) works for an unlinked equity or bond fund
  too: it reads justETF now, with the same 1-minute cooldown (429). A failure answers 503 `EXPOSURE_FETCH` and is
  recorded; "not covered" answers 200 with the lists unchanged. Any other unlinked instrument still gets 409.
- **Typing**: `PUT /exposure` on an unlinked instrument saves a sent list as `TYPED`, as before. Sending an empty
  list clears it and clears `exposure_fetched_at`, so the next run fills it from justETF ("Use automatic data"), as
  for linked instruments.
- **Linking** and **unlinking** are unchanged: linking replaces the lists the page publishes (and `JUSTETF` ones it
  doesn't publish are kept or refreshed as described in "Gaps"); unlinking turns every list into `TYPED`, so justETF
  only fills the lists that are empty afterwards.
- **Response**: `ExposureResponse` gains `automatic: { asOf, fetchedAt, error } | null`, non-null exactly when the
  instrument is unlinked and an equity or bond fund (`fetchedAt` null before the first read, `error` null after a
  success or when justETF does not cover the fund). `justEtfUrl` is set for those instruments even before the first
  read. The instrument list's `exposureSource` stays null for them.
- The concurrency rule is the same: the network call runs outside any transaction, and the write locks the row and
  goes ahead only if the instrument is still unlinked and an equity or bond fund, so a link, an asset-class change or
  a deletion meanwhile wins.

## Behaviour

### Linking

The Exposure editor (Instruments → "Esposizione") gains a field "Pagina del fondo (iShares o Vanguard, in inglese)".
Saving a link:
1. **Parse** the pasted URL into `issuer + productId + slug` (query and fragment are stripped). Anything else gets a
   400 `EXPOSURE_SOURCE_URL`.
2. **Fetch** the page, which the server builds from those parts.
3. **Check** that the page's ISIN equals the instrument's ISIN. Otherwise: 400 `EXPOSURE_ISIN_MISMATCH` with `pageIsin`.
4. **Save**: replace the weights and return them.

If any step fails, **nothing is persisted**: no link, no error, no weights. The coded error is returned.

### While linked

- The page's lists are read-only in the editor (a list it doesn't publish can be typed: see "Gaps"). It shows "Dati iShares al 10/12/2026 · aggiornati 2 giorni fa", an
  **"Aggiorna ora"** button and a "Rimuovi collegamento" button.
- **Unlink** keeps the weights, makes them editable again, and clears `as_of`, `fetched_at` and `error`.
- A manual `PUT /exposure` of a list the page publishes gets a 409 `EXPOSURE_LINKED`. The check runs after the row
  lock.
- After link, refresh or unlink, the modal stays open and the form re-mounts, keyed on `updatedAt` plus the source.

### Keeping it fresh

The first version had no scheduler ("only while someone uses the app"). Since the app runs on an always-on home
server (2026-12-15), the hourly scheduled run (`ScheduledRefreshJob`, 08:30 to 22:30 Europe/Rome on weekdays, docs/phase-3-investments.md)
also runs the refresh below, so breakdowns stay fresh even if nobody opens the app. So:
- when `GET /reports/exposure` or the instrument list is served, and in the scheduled run, linked instruments whose last
  *attempt* (`exposure_fetched_at`) is **30 days** old or more (a day after a failure) are queued on
  `MarketDataRefresher`'s single worker thread, together with the unlinked equity and bond funds read by ISIN that are
  due;
- fetches are spaced by `maney.market-data.request-spacing` (2 s), redirect hops included, by the page fetcher's own
  pacing lock, shared by every issuer (not the price provider's lock: different sites);
- the request that triggered the refresh returns at once with the stored weights, and the next poll shows the new ones;
- changing an instrument's asset class clears `exposure_fetched_at`, so the page (or justETF) is read again on the
  next list or report (sectors are read for equity funds only);
- "Aggiorna ora" fetches synchronously, with a per-instrument **cooldown of 1 minute** (429 otherwise).

### Failure

- A failed fetch never touches the weights. It records `exposure_fetch_error` (truncated to 255 chars) and
  `exposure_fetched_at`, **in its own committed transaction**.
- The editor shows "Ultimo aggiornamento non riuscito: …", and the Instruments list shows a small warning on that row.
  The next success clears the error.
- "Aggiorna ora" returns the error: 503 with code `EXPOSURE_FETCH`, like the other "outside service failed" answers.
  `ServiceUnavailableException` gains an optional `ErrorCode`.
- Specific failures with clear messages:
  - 403 (blocked by the site);
  - 404 (page gone);
  - no data on the page;
  - a label Maney cannot map (the message names it);
  - a dimension that had weights and now comes back empty from the same page (a first link, or a switch to another
    page, replaces the weights, typed ones included);
  - an ISIN mismatch.

### Concurrency

- The network call runs outside any transaction.
- The write (`replaceFromSource`, or the failure record) takes `findByIdForUpdate`. It goes ahead only if the stored
  link is still the one that was fetched; otherwise the result is dropped. So a slow refresh never overwrites a newer
  link, an unlink, or weights typed by hand.

### Times

- `exposure_updated_at` = when the weights last changed (by hand or by a successful fetch).
- `exposure_fetched_at` = the last attempt.
- `exposure_as_of` = the issuer's date: the older of the two dimensions' dates when both are present.

## Mapping and normalization

- **Countries**:
  - iShares: by `code`, which must be known to `CountryInfo`. `CASHD_C` and `OTHR` are skipped.
  - Vanguard: by name, matched case-insensitively against the JDK's English display names, with an alias table:
    "United States of America" → US, "South Korea"/"Korea" → KR, "Taiwan" → TW, "Hong Kong" → HK, "Czech Republic"
    → CZ, "Russia" → RU, "Turkey" → TR, …
  - The known cash/other labels are skipped; any other unmapped label **fails the fetch**.
- **Sectors**:
  - iShares: GICS English names map 1:1; "Communication" → `COMMUNICATION_SERVICES`. Cash/derivatives and "Other" are
    skipped. Anything else that doesn't map fails the fetch.
  - Vanguard: ICB codes map as follows. Technology → `INFORMATION_TECHNOLOGY`, Telecommunications →
    `COMMUNICATION_SERVICES`, Basic Materials → `MATERIALS`, and the rest one to one. This is an approximation, and the
    UI hint says so.
- **Weights**:
  - drop values ≤ 0;
  - if a dimension adds up to more than 100, scale it to 100;
  - round to **2 decimals**, the API's contract, with largest-remainder rounding so the sum stays ≤ 100;
  - drop entries that end up at 0;
  - what is left up to 100 becomes `OTHER` in the reports, as today.
- **Empty pages**: a page that yields no country and no sector is a failure.
- **Validation**: `replaceFromSource` reuses `ExposureService`'s parsing and validation. Any `EXPOSURE_KEY` or
  `EXPOSURE_TOTAL` it raises becomes a fetch error, not a 400 that points at rows the user never sent.

## Security

The server fetches pages based on user input, which is a server-side request forgery risk. So:
- only the parts are stored: `exposure_source_issuer`, `exposure_source_product`, `exposure_source_slug`. Each issuer
  builds its URL from a constant scheme and host plus validated parts, so user text never reaches the HTTP client;
- parsing a pasted URL:
  - only `https`, no userinfo, no port;
  - the lowercased host must be exactly `www.ishares.com`, `www.vanguard.co.uk`, `www.invesco.com` or
    `www.justetf.com`;
  - the path must match a full, anchored pattern, for example
    `^/(professional|personal)/product/etf/(equity|bond)/(\d+)/([a-z0-9-]+)/?$`;
  - query and fragment are stripped (justETF: only the `isin` parameter is read, and must be an ISIN); at most 500
    chars;
- each issuer's `ExposureSource` owns its host and path rules. The URL parser is the union of the sources' `parse()`,
  so a new issuer is one class plus a fixture;
- redirects: `Redirect.NEVER`, then at most 3 hops followed by hand. Each `Location` is resolved and must parse with
  the same source's rules;
- data requests (Invesco's API, `ExposureSource.dataUrls`): each URL is built from constants plus the ISIN, the locale
  and the chart settings read from the page, each checked against a strict pattern (`[A-Z]{2}[A-Z0-9]{9}[0-9]`,
  `[a-z]{2}_[A-Z]{2}`, `[A-Za-z]{1,40}`; other settings are dropped). The fetcher sends one only when the source's
  `isDataUrl` accepts it: host exactly `dng-api.invesco.com`, an anchored path and query, no fragment. Data requests
  follow no redirect. justETF's "Show more" URLs are rebuilt from constants plus the page version and the ISIN, each
  checked (`[0-9]{1,6}(-[0-9]{1,6}(\.[0-9]{1,6}){0,3})?`), only when the link names the page's own ISIN;
- cookies: only for a source that keeps the session (justETF). The page's `Set-Cookie` pairs are kept when they are
  plain tokens (along redirect hops too, all on the source's host), and sent back only with that read's data
  requests, which `isDataUrl` limits to `www.justetf.com`.
  Nothing is stored;
- timeouts 10 s; the response is capped at 8 MB after decompression; the User-Agent is the same browser one as the
  Google Finance provider, except for Invesco (above).

## Backend

- `V13__exposure_source.sql` adds to `instrument`:
  - `exposure_source_issuer varchar(16)`;
  - `exposure_source_product varchar(64)` (the issuer's path parts, e.g. `uk/individual/251882` or
    `professional/equity/9679`);
  - `exposure_source_slug varchar(200)`;
  - `exposure_as_of date`;
  - `exposure_fetched_at timestamptz`;
  - `exposure_fetch_error varchar(255)`.
- Classes in `marketdata`:
  - `ExposureSource` interface: `issuer()`; `parse(URI) → Optional<SourceRef>`; `url(SourceRef) → URI`;
    `read(String page, SourceRef) → FetchedExposure(isin, asOf, countries, sectors)`. `read` is pure and tested on
    fixtures.
  - `IsharesExposureSource` and `VanguardExposureSource`. A shared `ExposurePageFetcher` handles HTTP, redirects, the
    size cap, pacing, and 403/404.
  - The beans live in a `@Configuration` with `@ConditionalOnBooleanProperty("maney.market-data.enabled",
    matchIfMissing = true)`, like `MarketDataConfig`. With no sources (tests, offline), link and refresh answer 503
    "Market data is disabled", as `MarketDataService` does.
  - `ExposureSourceService` coordinates link, unlink, refresh, the on-demand stale refresh and the cooldown. It is not
    transactional itself: it calls short transactional writers in `ExposureService`, so a failure record commits on
    its own.
- Endpoints:
  - `PUT /instruments/{id}/exposure-source` `{ "url": "…" }` → 200 `ExposureResponse`;
  - `DELETE /instruments/{id}/exposure-source` → 200 `ExposureResponse`;
  - `POST /instruments/{id}/exposure-source/refresh` → 200 `ExposureResponse`, 503 `EXPOSURE_FETCH`, or 429.
- Response shapes:
  - `ExposureResponse` gains `source: { url, issuer, asOf, fetchedAt, error } | null`; `url` is the rebuilt canonical
    one; and `automatic: { asOf, fetchedAt, error } | null` for unlinked equity and bond funds (see "Automatic justETF
    by ISIN");
  - the instruments list gets `exposureSource: { issuer, error } | null`.
- New `ErrorCode`s, added to the `docs/phase-2-frontend.md` table: `EXPOSURE_SOURCE_URL` (400), `EXPOSURE_ISIN_MISMATCH`
  (400, `pageIsin`), `EXPOSURE_FETCH` (503), `EXPOSURE_LINKED` (409).
- No new settings: it reuses `maney.market-data.enabled` and `request-spacing` (and the scheduled run's
  `refresh-cron`). The 30-day age and the 1-minute cooldown are constants.
- Tests:
  - parsers on trimmed fixtures: iShares English, iShares Italian (refused at parse), Vanguard equity, Vanguard bond,
    no data, garbage;
  - mapping: country names and aliases, ICB codes, GICS names, an unmapped label failing, normalization (sum > 100,
    rounding, zero drop);
  - URL parsing: http, other hosts, look-alike hosts (`www.ishares.com.evil.test`, trailing dot), userinfo, ports,
    other paths, query and fragment stripped, a missing slug;
  - redirects: a redirect to an allowed path is followed; to another host it is refused; more than 3 hops fails;
  - integration test with a fake `ExposureSource` bean (no network):
    - link saves the weights; a mismatched ISIN gives 400 and nothing is saved; a failed link persists nothing;
    - refresh and its cooldown 429;
    - a failure keeps the weights and records the error, committed;
    - a manual PUT while linked gives 409; unlink keeps the weights and clears the status;
    - a dimension that comes back empty fails;
    - a stale instrument is queued when the report is served;
    - a slow refresh after unlink is dropped;
    - a bond fund's sectors are ignored.

## Frontend

- `api/instruments.ts`: `linkExposureSource`, `unlinkExposureSource`, `refreshExposureSource`.
- `ExposureEditor`:
  - the link field with a hint ("Incolla il link della pagina del fondo su ishares.com o vanguard.co.uk, in
    inglese");
  - the linked state: source line, Aggiorna ora, Rimuovi collegamento, read-only weights;
  - the form re-mounts on changes; the modal stays open;
  - errors through `ApiError.code`, with the new codes in `types/errors.ts` and both locales.
- `InstrumentsPage`: on the "Esposizione" action, a small badge per row: linked (issuer), failing (warning), or none.

## Out of scope

- Finding the issuer's own page from the ISIN (justETF is read by ISIN instead).
- Other issuers (Amundi, Xtrackers, SPDR…). Each can be added later as one `ExposureSource`.
- Holdings look-through.
- Currency weights from the issuer: they stay derived from countries.

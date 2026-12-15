# Phase 5: bank CSV import with per-row review (design and contract)

Goal: stop typing card payments by hand. The owner downloads a bank's CSV export, Maney proposes a category for every
row and spots the ones already entered, and the owner reviews the rows and confirms them. This stays semi-manual, as
decided: every row is accepted or skipped by a person, never booked silently.

The owner's banks (from the sheet's "Da" column): Revolut and Trade Republic. Formats differ and change over time, so
the importer works with **column mappings**: built-in presets plus a mapping the user defines once per account and
Maney remembers.

## Packages and ownership

| Package | Owns | Depends on |
|---|---|---|
| `bankimport` (new) | Import batches, staged rows, mappings, category suggestions, duplicate detection, commit | `ledger` (creates transactions through `TransactionService`) |

Committed rows become ordinary `EXPENSE` / `INCOME` / `TRANSFER` ledger transactions, with `import_key` set so the
same bank row is never imported twice.

## Data model (`V8__bank_import.sql`)

- **`bank_mapping`** (user_id, name, account_id nullable, preset nullable, settings jsonb, created/updated): how to
  read a CSV.
  - settings: delimiter, decimal separator, date format, header row index, the column for date, amount (or separate
    debit/credit columns), description, counterparty (optional), currency (optional), fee (optional), state/status
    (optional) with the values to skip (e.g. `REVERTED`, `DECLINED`, `PENDING`), and the external id column
    (optional).
  - Presets are code, not rows: `REVOLUT` (header `Type,Product,Started Date,Completed Date,Description,Amount,Fee,Currency,State,Balance`;
    date = Started Date (Completed Date until 2026-12-14), skip states other than `COMPLETED`, amount − fee) and `GENERIC` (the user maps the columns).
    A Trade Republic preset is added once a sample export is available. Until then the user maps it with `GENERIC`.
- **`bank_import`** (id, user_id, account_id, mapping snapshot jsonb, file_name, uploaded_at, status
  `REVIEW`|`COMMITTED`|`DISCARDED`, counts).
- **`bank_import_row`** (id, import_id, row_number, booked_on, amount, currency, description, counterparty,
  external_id, fingerprint, status `PENDING`|`ACCEPTED`|`SKIPPED`|`DUPLICATE`, kind `EXPENSE`|`INCOME`|`TRANSFER`,
  category_id, transfer_account_id, note, tags text[], suggestion_source `RULE`|`HISTORY`|`NONE`, duplicate_of
  transaction_id nullable, transaction_id nullable once committed).
- **`category_rule`** (user_id, pattern, match `CONTAINS`|`EQUALS`|`REGEX`, category_id, kind, priority, hits,
  last_used_at): rules learned from reviews or written by the user.

Everything is scoped by user_id; a row is reached only through its import's user.

## Flow

1. **Upload:** `POST /api/bank-imports?accountId=&mappingId=|preset=` with the CSV (text/csv, at most 5 MB and
   20,000 rows).
   - The file is parsed with the mapping. Unparseable rows become row errors, shown in the review.
   - It returns the import with its rows (status REVIEW). Nothing touches the ledger yet.
   - The account must be the user's; its currency must match the file's currency column when there is one, otherwise
     it's a row error.
2. **Suggestions** for every row:
   - **Category:** the first matching `category_rule` (by priority, then hits). Otherwise the category of the most
     recent ledger transaction whose note or description shares the normalized merchant text: lower-case, digits and
     punctuation removed, card-terminal suffixes such as "*1234" removed. Otherwise none.
   - **Kind:** amount < 0 → EXPENSE, > 0 → INCOME. Descriptions that match one of the user's other accounts' names or
     known transfer patterns (`Top-up`, `To <name>`, `Bonifico a …`) → TRANSFER, with the other account suggested.
   - **Duplicates:**
     - The fingerprint (account, date, amount, normalized description, external id) equals a previous import's row →
       `DUPLICATE` (already imported).
     - A ledger transaction on the same account with the same amount, within ±3 days, that is not linked to an import
       → `duplicate_of` set and the status left PENDING, shown as "possible duplicate: already entered by hand?". The
       default action is skip.
3. **Review:** `GET /api/bank-imports/{id}` and `PATCH /api/bank-imports/{id}/rows` (a batch of
   `{rowId, status, kind, categoryId, transferAccountId, note, tags}`).
   - The UI shows a table: filters for pending / duplicates / uncategorized, keyboard navigation, bulk "accept all
     with a category", per-row edit.
   - When a row's category is changed and accepted, Maney offers "remember: <merchant> → <category>", which creates
     or updates a `category_rule`.
4. **Commit:** `POST /api/bank-imports/{id}/commit`, in one transaction.
   - Every `ACCEPTED` row becomes a ledger transaction, with `import_key = sha256(fingerprint)` and the description as
     the note unless the user edited it.
   - A TRANSFER row becomes a TRANSFER with two postings: this account and the chosen one. If the other side already
     exists as a transfer (from that account's own import), the row is marked a duplicate during review.
   - Rows still `PENDING` block the commit (409, listing them).
   - Afterwards the import is `COMMITTED` and read-only.
   - `DELETE /api/bank-imports/{id}` discards an import in review.
5. **Reconciliation hint:** if the file has a balance column, the last row's balance is compared with Maney's balance
   on that date after the commit. A difference is shown with a link to "Imposta saldo".

## API summary

- `GET /api/bank-mappings`, `POST`, `PUT /{id}`, `DELETE /{id}`. Also `GET /api/bank-mappings/presets`.
- `POST /api/bank-imports`, `GET /api/bank-imports` (history), `GET /{id}`, `PATCH /{id}/rows`, `POST /{id}/commit`,
  `DELETE /{id}`; `POST /{id}/suggest` asks Jev for categories (docs/jev-suggestions.md).
- `GET /api/category-rules`, `POST`, `PUT /{id}`, `DELETE /{id}`.

Errors: RFC 9457 as usual. Another user's import, row or mapping → 404.

## Frontend

- **"Importa da banca"** page:
  - choose the account and the preset or saved mapping, then upload;
  - for `GENERIC`, a mapping step with a preview of the first 10 rows and dropdowns per column, saved for next time;
  - then the review table with the quick-add category picker (the same component).
- **Rules page** under Categorie: list, edit, delete, test a pattern against recent descriptions.
- Desktop-first; usable on mobile for small files.

### Sharing a statement from the phone (Android)

The installed app is in Android's share menu for CSV files, so a statement goes from the bank's app to Maney without
saving it first.

- The manifest's `share_target` (`vite.config.ts`) makes Android post the file to `/share-target`. The service worker
  answers (`public/share-target.js`): it keeps the file in a cache on the device and opens `/bank-import?shared=file`.
  Nothing reaches the server until the user uploads.
- The page reads the file and deletes the stored copy. A file older than 15 minutes is not offered.
- The account is the one that files with the same first line last went to from this device; otherwise the user picks it.
- The app must be installed from Chrome with **Add to Home screen → Install**. A plain shortcut is not in the share menu;
  `about://webapks` lists the real installs. A Tailscale-only address works. An app installed before this feature needs
  Chrome to update it, or a reinstall.
- iPhone web apps can't be in the share menu: see the next section.

### Sharing a statement from the iPhone

An Apple shortcut, which can be in the share menu, sends the file to the server. The user builds it once, following the
guide in **Settings → Import from the iPhone**. It then waits in an inbox until the user imports or discards it in Maney.

- **Upload key**: the shortcut has no login, so it sends `Authorization: Bearer maney_…`. One key per user, 256 random
  bits, shown once; the server keeps its SHA-256 (`upload_key`). Creating a new key replaces the old one.
- **What the key opens**: only `POST /api/shared-statements`. That call takes the user from the key and ignores the
  session, so it needs no CSRF token. Everything else, reading the inbox included, needs the login.
- `POST /api/shared-statements`: body = the file itself (not a form), any other content type. Answers one sentence of plain text in the phone's
  language (`Accept-Language`), errors included, because the shortcut shows it as a notification: 201, 400 (empty, over
  5 MB, not a CSV), 401 (key).
- `GET /api/shared-statements` (id and time, newest first), `GET /{id}/content`, `DELETE /{id}`: the logged-in user's
  own; anything else is a 404.
- `GET /api/upload-key` (active, created, last used), `POST` (create or replace), `DELETE` (turn off).
- **Limits**: the latest 10 files per user, for 7 days. Expired ones are never returned, and are deleted the next
  time anyone opens or fills an inbox. "Delete all my data" deletes the files and the key.
- The dashboard and the bank import page list the waiting files. "Import" opens `/bank-import?shared=<id>`, which picks
  the file as the Android sharing does; a successful upload removes it from the inbox.
- The phone must reach the server, so Tailscale has to be on.
- The guide's wording follows the screens of iOS 27.3 (checked in the simulator, Italian and English). The address is
  pasted last because the Shortcuts editor clips the action after a long one and hides its arrow.
- `src/ios.css` keeps form fields at 16px on iPhone and iPad: below that, iOS zooms the page in and leaves it zoomed.

## Tests

- The parser with each preset, Italian and English formats, debit/credit columns.
- Suggestion priority.
- Duplicate detection: re-upload and hand-entered matches.
- Commit creates the right postings, including transfers.
- Pending rows block the commit; another user can't see or commit an import.
- Re-importing the same file adds nothing.

## Clarifications (backend implementation)

Decisions taken while building the backend; the API above is unchanged unless noted.

- **Upload body**: the raw file (`text/csv`, `text/plain` or `application/octet-stream`), not multipart. Optional
  `fileName` query parameter. 5 MB is checked on bytes: a `Content-Length` over 5 MB is refused before reading, and the
  body is read as a stream capped at 5 MB + 1 byte (so a chunked upload cannot grow past it). The text is read as UTF-8, or as Windows-1252 when it is not
  valid UTF-8 (older Italian bank exports). Exactly one of `mappingId` / `preset` is required; `preset=GENERIC` is a
  400 (its columns only exist in a saved mapping). `accountId` is always required. Response: 201 with the import.
- **Mapping settings** (`bank_mapping.settings`, also returned by `GET /api/bank-mappings/presets`): `delimiter`
  (one character), `decimalSeparator` (`.` or `,`), `dateFormat` (Java `DateTimeFormatter` pattern; a time part is
  read and dropped; invalid dates such as 31/02 are rejected; quoted literals like `'T'` are fine). On save the pattern
  must format and read back a full date (day, month and year), so `dd/MM` or `MM/yyyy` is a 400 at save rather than a
  failure at upload; a date that still cannot be read is a row error, `headerRow` (1-based, default 1), `dateColumn`, then
  either `amountColumn` or `debitColumn`/`creditColumn` (amount = |credit| − |debit|, so a debit is money out with or
  without a minus), `descriptionColumn`, `counterpartyColumn`, `currencyColumn`, `feeColumn` (subtracted: amount − fee, after `invertSign`),
  `stateColumn` with `skipStates` and/or `keepStates` (when `keepStates` is set, other states are skipped),
  `externalIdColumn`, `balanceColumn`, `invertSign` (for banks that write expenses as positive numbers; the sign is
  inverted first, then the fee is subtracted, so a fee always takes money out). Columns are
  named by header text, case-insensitive. A mapped column missing from the file rejects the whole file (400). The
  REVOLUT preset uses `keepStates: [COMPLETED]`. Amounts accept a currency sign, thousands separators, a trailing minus
  or parentheses; more than two decimals, zero amounts, empty or invalid dates are row errors. A thousands separator is
  accepted only before groups of exactly three digits (`1.234,56`, `1,234.56`), so `12.50` read with a decimal-comma
  mapping, or `12,50` with a decimal-point one, is a row error instead of 1250.
- **Row errors** are stored on the import (`errors: [{row, message, warning}]`, `row` = CSV record number, header = 1 when it
  is the first line) and do not block the commit. A row whose currency differs from the account's is a row error.
  `rowsRead` counts non-blank data rows, `rowsSkipped` those left out for their state. Problems that did not stop a row
  are stored the same way with `warning: true` and returned separately as `warnings` (not counted in `errorCount`);
  today the only one is a slow REGEX rule (see below).
- **Fingerprint** = sha256 of `account | date | amount | description and counterparty (lower-case, spaces collapsed;
  digits kept) | external id | n`, where `n` numbers identical rows within the file, so two identical coffees on the
  same day are two movements. `import_key = sha256(fingerprint)`.
- **Already imported (`DUPLICATE`)**: the fingerprint equals a row of another import of the same user into the same
  account that is in review or committed (discarded imports are ignored), or its import key is already in the ledger.
  `duplicateOf` is the transaction the earlier row created, when there is one. Consequence: uploading the same file
  twice while the first is still in review marks the second copy's rows as duplicates; the user can still accept them,
  and the commit refuses (409) rows whose import key reached the ledger in the meantime.
- **Possible hand-entered duplicate**: a ledger transaction with a posting on the same account with the same signed
  amount within ±3 days, *not created by a bank import* (rows imported from the spreadsheet count as hand-entered,
  since they were typed in the sheet). Adjustments and trades never match. Rows and transactions are paired one to one
  across the whole file, closest dates first (then row number, then transaction id): a row with a same-day match never
  loses it to a row further away. The row stays `PENDING` with `duplicateOf` set and `possibleDuplicate: true`
  (`possibleDuplicate` = `duplicateOf` set and status not `DUPLICATE`).
- **Other side of an imported transfer**: a `TRANSFER` transaction created by an import into *another* account, same
  signed amount on this account within ±3 days → `DUPLICATE`, `duplicateOf` set.
- **Other side still in review** (both statements uploaded before either is committed): when an import in review is
  read, each of its pending/accepted rows is paired (one to one, closest date first) with a `PENDING`/`ACCEPTED`
  `TRANSFER` row of the user's *other* imports in review whose `transferAccountId` is this account, opposite amount,
  within ±3 days (a row already set as a transfer must name that import's account). The row then carries
  `otherSideImportId` and `otherSideRowId` (new response fields) and `possibleDuplicate: true`; it stays `PENDING`.
  This is computed at read time, so no column was added (V8 is frozen) and it updates as the other import changes.
- **Transfer already booked at commit**: before booking anything, the commit locks the accounts it touches (this one
  and every accepted transfer's other account, `SELECT ... FOR UPDATE` in id order) and checks every accepted
  `TRANSFER` row against the ledger as it is now: an existing `TRANSFER` between this account and the row's other
  account, with the row's signed amount on this account, within ±3 days. Matches are paired one to one, closest first.
  A transaction that is already the row's own `duplicateOf` (the user saw the warning and accepted anyway) does not
  count. If any row matches, those rows are saved as `DUPLICATE` with `duplicateOf` set and the commit answers **409**
  listing them (`"... are now marked as duplicates: row 2. Check them and commit again."`); nothing is booked. This
  409 is the one conflict that does not roll back (`TransfersAlreadyBookedException`), so the user sees the marked rows
  and can commit again or change them back.
- **Other side already booked (read time)**: the same ledger check also runs whenever an import in review is read
  (`GET /{id}`, and the responses of upload and `PATCH /rows`), so a row whose other side was committed (or typed in)
  after this file was uploaded is pointed out before the commit refuses it. Candidates are the `PENDING`/`ACCEPTED`
  rows with no `duplicateOf` yet; a row not set as a transfer, or set as one without an account, matches any
  `TRANSFER` with its signed amount on this account within ±3 days, a row set as a transfer only one with that other
  account; transactions some row of this import already has as `duplicateOf` are left out; one to one, closest first.
  The row then carries `duplicateOf` = that transaction and `possibleDuplicate: true` (and no `otherSide*`: a row with
  a booked other side is left out of the in-review pairing), so the UI's possible-duplicate handling applies (pending
  ones are auto-skipped when the review opens, with the banner). Nothing is stored: it is one ledger query per read
  over the candidate rows' dates, and the status stays as it is. Consequence: accepting such a row anyway still gets
  the commit's 409 `TRANSFER_ALREADY_BOOKED` once (the read-time match is not an acknowledgement); after it the row is
  `DUPLICATE` with `duplicateOf` stored, and accepting it again books it.
- **Kind suggestion**: TRANSFER when the normalized text contains, as whole words, the name of one of the user's
  other non-archived accounts in the same currency (longest name wins; that account is suggested), or a top-up word
  (`top up`, `topup`, `ricarica`, `giroconto`: TRANSFER with no account, the user picks it). "To <name>" and
  "Bonifico a <name>" are therefore transfers only when `<name>` is one of the user's accounts: a "To Mario Rossi" is a
  payment to a person and stays an expense. Since the statement adapters, an own account's IBAN comes first and a
  matching rule comes before the top-up words (docs/statement-adapters.md, "Implementation notes").
- **Category suggestion** (expenses and incomes only; transfers get none):
  - Rules are tried by `priority` **descending** (default 0, range −1000..1000), then `hits` descending, then id. A
    rule with a `kind` (EXPENSE or INCOME; TRANSFER is refused) only matches rows of that kind; no kind matches both.
    CONTAINS and EQUALS compare case-insensitively, and also after merchant normalization; they are tried on the
    description, the counterparty and both together. REGEX is a Java regular expression found anywhere, case
    insensitive (validated on save; back-references `\1`..`\9` and `\k<name>` are a 400). A REGEX sees at most the
    first 500 characters of a text and gets 50 ms per match; one that runs out of time counts as no match, is not tried
    again for the rest of that file, and adds a warning naming the rule and the first row it timed out on. The same `match` + pattern (case-insensitive) + kind twice is a 409.
  - History: the most recent EXPENSE/INCOME transaction of the same kind with a category whose normalized note contains
    the merchant's words or whose words the merchant contains (whole words, at least 3 letters). The merchant is the
    normalized counterparty when the file has one, otherwise the normalized description.
  - Normalization: lower-case; a card-terminal suffix (an asterisk followed by a token containing a digit, e.g.
    `*1234`, `*2K4L5`) removed; everything that is not a letter removed; spaces collapsed. `PayPal *Netflix` keeps
    "netflix".
  - Rows store `suggestedRuleId` (new column, not in the original model) so hits can be counted: at commit, a rule gets
    a hit (and `lastUsedAt`) for every accepted row whose final category is still the rule's.
- **Review** (`PATCH /{id}/rows`, body `{"rows":[...]}`, 1 to 20,000 items): each item *replaces* the row's status,
  kind, category, transfer account, note and tags (null clears; status and kind are required). The batch is all or
  nothing. Checks: the kind is EXPENSE/INCOME/TRANSFER and fits the sign (money out cannot be an income, money in
  cannot be an expense); ids must be the user's (404 otherwise, including a row of another import); an `ACCEPTED` row
  must be a valid ledger transaction (`TransactionService.problemWith`, e.g. a transfer needs a different account in
  the same currency). A `transferAccountId` on a non-transfer row is dropped. Tags are trimmed and de-duplicated
  case-insensitively. The response is the whole import.
- **Remember**: an item with `"remember": true` (it needs a category and kind EXPENSE or INCOME) creates or updates
  the CONTAINS rule `<merchant>` (the row's `merchant` field) for that kind, and fills in that category on the other
  `PENDING`, uncategorized rows of the same kind in this import that the rule matches (rows in the same batch are left
  as sent). The merchant (and so the rule's pattern) is cut to 255 characters at a word boundary. At most 200 items per
  batch may have `remember: true` (400 otherwise); the user's rules are loaded once per batch. The plain rules CRUD is the other way to write rules.
- **Commit**: 409 listing the pending rows' numbers (`"5 rows are still to review: rows 2, 3, 4, 5, 6"`, at most 30
  listed); 409 also if an accepted row's import key is already in the ledger. Rows are recorded oldest first through
  `TransactionService.record` with `counted` left to its default. Note = the user's note, otherwise description and
  counterparty (up to 255 characters). Committed and discarded imports are read-only (409 on PATCH, commit, DELETE). PATCH, commit and DELETE lock the
  import row (`SELECT ... FOR UPDATE`), so a discard during a commit waits and then gets 409, and two commits of
  imports sharing an account (both sides of a transfer) run one after the other.
- **Discard** (`DELETE /{id}`, 204): the import stays in the history as `DISCARDED`, its rows are deleted.
- **Reconciliation**: the statement balance is the balance column of the latest-dated row (the last such row when
  the file lists oldest first, the first when it lists newest first). `reconciliation` is null without a balance
  column; before the commit it has `statementBalance` and `date` only; after it also `maneyBalance` (the account's
  balance at the end of that date, computed when the import is read) and `difference` = statement − Maney.
- **History list** (`GET /api/bank-imports`): newest first, without rows; `counts` by status and `errorCount`.
- **Deletes**: deleting a category deletes its rules and clears it from staged rows; deleting an account (only
  possible without postings) deletes its imports; deleting a ledger transaction clears `transactionId`/`duplicateOf`
  on rows. Deleting a mapping changes no import (each keeps a copy of the mapping it was read with).
- **Error codes**: every 400/409 of the bank import, mappings and category rules carries a `code` (table in
  `docs/phase-2-frontend.md`, "Error codes"), plus machine-readable properties where they help the UI:
  - about one row (review and commit): `rowNumber`, the row's CSV record number (as in `rows[].rowNumber`).
    Codes: `ROW_KIND_NOT_ALLOWED`, `ROW_KIND_SIGN`, `ROW_INVALID`, `ROW_REMEMBER_NEEDS_CATEGORY`,
    `ROW_REMEMBER_NO_MERCHANT`;
  - about several rows (commit 409s): `rowNumbers`, every affected row (the English `detail` lists at most 30).
    Codes: `IMPORT_PENDING_ROWS`, `IMPORT_ROWS_ALREADY_IMPORTED`, `TRANSFER_ALREADY_BOOKED`;
  - `IMPORT_NOT_OPEN` (PATCH, commit or DELETE of a committed or discarded import): `importStatus`;
  - file problems at upload: `CSV_UNREADABLE`, `CSV_INVALID`, `CSV_EMPTY`, `CSV_TOO_LARGE` (`maxBytes`),
    `CSV_TOO_MANY_ROWS` (`maxRows`), `CSV_NO_HEADER_ROW` (`headerRow`), `MAPPING_COLUMN_MISSING` (`columns`, the
    missing names as written in the mapping), and since the statement adapters (docs/statement-adapters.md)
    `STATEMENT_FORMAT_UNKNOWN`, `STATEMENT_FORMAT_MISMATCH` (`format`, `detectedFormat` when one fits) and
    `STATEMENT_NO_ACCOUNT_SECTION` (`currencies`);
  - mapping problems (on save, and at upload since the settings are checked again): `MAPPING_INVALID_DATE_PATTERN`,
    `MAPPING_AMOUNT_COLUMNS`; a mapping name already used is `DUPLICATE_NAME`; an upload with both `mappingId` and
    `preset` is `MAPPING_OR_PRESET_REQUIRED` (with neither, the format is detected), `preset=GENERIC` is
    `GENERIC_NEEDS_MAPPING`;
  - accounts: an IBAN another account of the user has is `IBAN_IN_USE` (409, `accountId`);
  - rules: `RULE_INVALID_REGEX`, `RULE_BACKREFERENCE`, `RULE_INVALID_KIND` (TRANSFER), `RULE_DUPLICATE` (409);
    more than 200 `remember` items in a batch is `REMEMBER_LIMIT` (`maxRemembered`).
  - Jev suggestions (`POST /{id}/suggest`, docs/jev-suggestions.md): no key on the server is
    `ASSISTANT_NOT_CONFIGURED` (409); a committed or discarded import is `IMPORT_NOT_OPEN` (`importStatus`); a call
    while another for the same import runs is `SUGGESTION_RUNNING` (409).
  Row errors and warnings stored on the import (`errors`, `warnings`) are not problems and carry no code.
- **Upload cost**: staged rows are inserted in JDBC batches (`BankImportRowInserts`) and read back once, instead of one
  `INSERT ... RETURNING` per row (identity ids rule out Hibernate's batching); the ledger lookups for hand-entered and
  other-side duplicates run only when some row is not already a fingerprint duplicate, and only over those rows'
  dates. A 2000-row upload takes about 0.2-0.3 s in the integration test (`BankImportPerformanceIntegrationTest`).
- **Not done here**: a server-side preview of the first rows for the GENERIC mapping step (the frontend can read the
  first lines of the file itself), and the Rules page's "test a pattern against recent descriptions".

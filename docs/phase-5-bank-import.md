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
    date = Completed Date, skip states other than `COMPLETED`, amount − fee) and `GENERIC` (the user maps the columns).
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
  `DELETE /{id}`.
- `GET /api/category-rules`, `POST`, `PUT /{id}`, `DELETE /{id}`.

Errors: RFC 9457 as usual. Another user's import, row or mapping → 404.

## Frontend

- **"Importa da banca"** page:
  - choose the account and the preset or saved mapping, then upload;
  - for `GENERIC`, a mapping step with a preview of the first 10 rows and dropdowns per column, saved for next time;
  - then the review table with the quick-add category picker (the same component).
- **Rules page** under Categorie: list, edit, delete, test a pattern against recent descriptions.
- Desktop-first; usable on mobile for small files.

## Tests

- The parser with each preset, Italian and English formats, debit/credit columns.
- Suggestion priority.
- Duplicate detection: re-upload and hand-entered matches.
- Commit creates the right postings, including transfers.
- Pending rows block the commit; another user can't see or commit an import.
- Re-importing the same file adds nothing.

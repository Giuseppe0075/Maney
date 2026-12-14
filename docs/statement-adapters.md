# Bank statement adapters (design and contract)

Today one CSV parser reads every file through `MappingSettings` (a fixed header row and column names): the Revolut
CSV export as a preset, any other bank through a saved column mapping. Real statements don't fit that:

- **Trade Republic** (transaction export CSV): one list mixing card payments, transfers, direct debits, interest (with
  tax withheld), saveback rewards and ETF purchases, with MCC codes and counterparty IBANs.
- **Revolut report** (the statement Revolut now emails/exports, Italian here): several sections (summaries, current
  accounts, savings, investments); the transactions table sits at a line that changes every month; dates like
  `4 dic 2026`; amounts like `-79,80€`; and the file is double-encoded UTF-8 (`€` stored as `â‚¬`, `à` as `Ã `).

So the importer becomes an **adapter per format**: each adapter turns its file into the same generic statement, and
the rest of the import (staging, duplicates, transfers, rules, Jev, review, commit) only sees that.

## The generic statement

```java
record Statement(
        List<StatementRow> rows,
        List<RowError> errors,      // row problems and warnings, as today
        int rowsRead,
        int rowsSkipped,            // rows the adapter left out on purpose (each with a warning saying why)
        String accountIban,         // the statement's own IBAN when the file says it, else null
        BigDecimal closingBalance,  // when the file says it (else the latest row balance, as today)
        LocalDate closingDate) {}

record StatementRow(
        long row,                   // the file's line/record number, for messages
        LocalDate date,
        BigDecimal amount,          // signed, as it moved the account (net of fees and tax withheld)
        String currency,            // null = the account's
        String description,
        String counterparty,        // the other party's name when known
        String counterpartyIban,    // when known
        String externalId,
        BigDecimal balance,
        String merchantCategory,    // human-readable merchant type, e.g. "Grocery stores, supermarkets" (MCC), or null
        KindHint kindHint) {}       // TRANSFER (a top-up or a move between own accounts), or null: decided as today
```

`ParsedRow` is replaced by `StatementRow` (or extended to it); `BankCsvParser.Result` by `Statement`.

## Adapters

```java
interface StatementAdapter {
    BankPreset format();
    /** True when the text is this adapter's format (looked up on the first lines / header only). */
    boolean recognizes(String text);
    Statement read(String text, Account account);   // account: its currency picks the section in multi-account files
}
```

- **`RevolutCsvAdapter`** (`REVOLUT`, the existing CSV export `Type,Product,Started Date,...`): today's
  behaviour (booked on the started date, i.e. when the user paid, since 2026-12-14; COMPLETED only, amount − fee, balance). Also `Type` = `TOPUP` → `kindHint TRANSFER`.
- **`RevolutReportAdapter`** (`REVOLUT_REPORT`, new): recognised by a line starting `Conti correnti` /
  `Current accounts` and a table header row starting `Data,Descrizione,Categoria` (Italian) or
  `Date,Description,Category` (English).
  - Reads the transactions tables under the current-accounts statements section (`Conti correnti Estratti conto delle
    operazioni` / `Current accounts Transaction statements`), sub-section per account (`Conto personale (EUR)`). Picks
    the sub-section whose currency (in brackets) is the account's; none → 400 `STATEMENT_NO_ACCOUNT_SECTION` naming the
    currencies found. Savings ("Conti deposito") and investment sections are ignored (one warning if they hold rows).
  - Table columns: `Data, Descrizione, Categoria, Denaro in entrata/uscita, Saldo, Imposte ritenute, Altre imposte,
    Costi` (English equivalents: `Date, Description, Category, Money in/out` or `Money out`/`Money in`, `Balance`,
    `Taxes withheld`, `Other taxes`, `Fees`; match case-insensitively). Rows end at `Totale`/`Total` or a blank row.
  - Date `d MMM yyyy` with Italian (`gen feb mar apr mag giu lug ago set ott nov dic`) or English month abbreviations,
    case-insensitive (the same file uses `dic` and `Mar`).
  - Amount: `Denaro in entrata/uscita` parsed with `,` decimal, `.` thousands, currency symbol stripped. Taxes and
    costs: when non-zero, subtracted (they are shown positive) and the row gets a warning, since the export doesn't say
    whether they are already included; the reconciliation with `Saldo` will show it.
  - Description = `Descrizione`. Counterparty: `Pagamento a favore di X` / `Pagamento da X` / `Payment to X` /
    `Payment from X` → X. `Categoria` = `Ricarica`/`Top-up` → `kindHint TRANSFER`. `Categoria` is not a merchant
    category (Esercente/Altri), so `merchantCategory` stays null.
  - `Numero di conto (IBAN)` of the chosen account's summary → `accountIban`; `Saldo di chiusura` → `closingBalance`
    (date = last row's date, or the period end if the file states it).
- **`TradeRepublicCsvAdapter`** (`TRADE_REPUBLIC`, new): recognised by the header
  `"datetime","date","account_type","category","type",...,"transaction_id","counterparty_name","counterparty_iban",...`.
  - Date = `date`. `externalId` = `transaction_id`. Currency = `currency`.
  - Amount = `amount` + `fee` + `tax` (fee and tax are signed negative when charged; e.g. interest `6.41` with tax
    `-1.67` credits `4.74`). Empty → 0.
  - `category` = `TRADING` (BUY/SELL of ETFs, savings plans): **skipped** with a warning "Trade (BUY FTSE Global
    All-Cap…): record it in Investments" — trades belong to `investments`. Only `CASH` rows are imported.
  - Card payments (`CARD_TRANSACTION`): description = `description`, counterparty = `name`, `merchantCategory` from
    `mcc_code` through an MCC table (`MerchantCategories`, ~150 common ISO 18245 codes with short English labels;
    unknown code → null). A positive card amount is a refund and stays income-signed as today.
  - Transfers and direct debits (`TRANSFER_*`): description = `description` (it names the real payee, e.g. "Sepa
    Direct Debit transfer to ACME CASA S.P.A. (IE…)", while `counterparty_name` can be the user themselves);
    counterparty = the name after `to`/`from`/`for` up to ` (` in the description, else `counterparty_name`;
    counterpartyIban = the IBAN in brackets, else `counterparty_iban`.
  - `INTEREST_PAYMENT`, `BENEFITS_SAVEBACK` and other CASH types: description = `description`, counterparty = `name`
    when present.
- **`GenericCsvAdapter`** (`GENERIC`): today's parser with a saved `MappingSettings`. Never auto-detected.

**Detection**: upload's `preset` becomes optional, with a new value `AUTO` (the default when neither `preset` nor
`mappingId` is given): the first built-in adapter that `recognizes` the text reads it; none → 400
`STATEMENT_FORMAT_UNKNOWN` ("Maney doesn't recognise this file: choose a saved column mapping"). An explicit preset
that doesn't recognise the file → 400 `STATEMENT_FORMAT_MISMATCH` naming the format it looks like, if any. The import
stores the format actually used (mapping snapshot gets `preset`), and `BankImportResponse` gains `format`.
`GET /api/bank-mappings/presets` lists the new presets (settings null for the non-mapping ones).

**Text repair (all formats)**: after decoding (BOM stripped, as today), if the text contains typical double-encoding
sequences (`Ã`, `â‚¬`, `Â `) and re-decoding its ISO-8859-1 bytes as UTF-8 succeeds without replacement characters,
use the repaired text. Applies to the whole file before detection.

## Own accounts by IBAN (V17)

- `account.iban varchar(34)` null, normalised (upper case, no spaces), validated loosely (`[A-Z]{2}\d{2}[A-Z0-9]{10,30}`),
  unique per user when set (409 `IBAN_IN_USE`). Account create/update request and response gain `iban`.
- Transfer detection (Suggester): before the name match, a row whose `counterpartyIban` (or an IBAN found in its
  description) equals the IBAN of another of the user's accounts (same currency, not archived) → `TRANSFER` to that
  account. The account being imported is never its own other side.
- On upload, when the statement declares `accountIban`: if the account has no IBAN, it is saved on the account and the
  import gets an info warning "Saved the statement's IBAN on this account"; if it differs, a warning "This statement is
  for IBAN …, the account has …" (the import still goes on).

## Merchant category on rows (V17)

- `bank_import_row.merchant_category varchar(100)` null; `BankImportRowResponse.merchantCategory`.
- Jev: the transaction state gains `"merchant_type": "<label>"` when present (a fact the model may lack; see the
  TypeSafe guidance). Wording in `JevQuestions` only.

## Migration `V17__statement_adapters.sql`

- `account.iban` + unique index `(user_id, iban) where iban is not null`.
- `bank_import_row.merchant_category`.
- `ck_bank_mapping_preset` replaced: `('REVOLUT', 'REVOLUT_REPORT', 'TRADE_REPUBLIC', 'GENERIC')` (`AUTO` is a request
  value only, never stored).

## Tests

- Fixtures under `backend/src/test/resources/statements/`, written by hand with the real files' structure but invented
  names, IBANs, merchants and amounts (never the owner's data): `trade-republic.csv` (card, refund, direct debit,
  outbound transfer to an own IBAN, inbound salary, interest with tax, saveback, two TRADING buys),
  `revolut-report-it.csv` (double-encoded, with summaries, EUR current account table with Esercente/Ricarica/Altri rows,
  savings section, Totale row), `revolut-report-en.csv` (same, English headers, correctly encoded),
  plus the existing Revolut CSV.
- Unit: each adapter (dates, amounts, fee/tax, counterparty/IBAN extraction, kind hints, MCC labels, skipped trades,
  section choice by currency, closing balance and IBAN), detection (each fixture recognised by exactly one adapter;
  unknown → error), text repair (repairs mojibake, leaves correct UTF-8 and plain ASCII alone).
- Integration (Postgres): upload each fixture with no preset → rows staged with the right amounts, kinds and
  counterparties; TR outbound transfer to the IBAN of the user's Revolut account is suggested as TRANSFER to it; the
  Revolut report saves its IBAN on an account without one; trades skipped with warnings; another user's account
  IBAN never matches; Jev request carries `merchant_type` for MCC rows (fake client).

## Frontend

- Upload: the format select gets **Automatic** first and as the default (then Revolut CSV, Revolut report, Trade
  Republic, and the saved mappings). The import header shows the detected format. Errors `STATEMENT_FORMAT_UNKNOWN` /
  `STATEMENT_FORMAT_MISMATCH` / `STATEMENT_NO_ACCOUNT_SECTION` translated.
- Accounts form: optional IBAN field (helper: "Used to recognise transfers between your accounts"). 409 `IBAN_IN_USE`.
- Review rows and quick review: `merchantCategory` shown dimmed under the description.
- i18n it + en.

## Implementation notes (backend)

- Code: `bankimport/service/` — `StatementAdapter`, `Statement`, `StatementRow`, `StatementText` (read, decode, BOM,
  repair), `StatementAdapters` (built-ins in detection order: Revolut CSV, Revolut report, Trade Republic; preset and
  mismatch handling), `RevolutCsvAdapter`, `RevolutReportAdapter`, `TradeRepublicCsvAdapter`, `GenericCsvAdapter`,
  `MerchantCategories`. `BankCsvParser` stays the column-mapping reader (used by REVOLUT and GENERIC) and holds the
  shared CSV and amount helpers; `BankMappingService.resolve` returns the adapter and the snapshot.
- `BankPreset` gains `REVOLUT_REPORT`, `TRADE_REPUBLIC` and `AUTO`. `AUTO` is not listed by `/presets` and a mapping
  cannot be saved with it (400 `VALIDATION`). The snapshot's `preset` is the format used: the detected one for an
  automatic upload, `GENERIC` for a saved mapping. `BankImportResponse.format` = `GENERIC` when the snapshot has a
  `mappingId` (imports made before V17 with a saved mapping keep the mapping's starting preset in `preset`), else its
  `preset`, else `GENERIC`.
- Both `mappingId` and `preset` given is still `MAPPING_OR_PRESET_REQUIRED`. A file that is not a CSV at all (an
  unclosed quote) stays `CSV_INVALID`/`CSV_EMPTY` rather than a format error.
- File-level warnings (the IBAN saved or different, savings/investment rows not imported, another account of the same
  currency in a report) have `row: 0`.
- Revolut report: the English report's amounts are read with a decimal point (`€1,130.10`), the Italian one's with a
  decimal comma; sections are recognised by their titles ending in `Riepiloghi`/`Summaries`/`Estratti conto delle
  operazioni`/`Transaction statements`; accounts by a title ending in `(XXX)`; the IBAN from a summary label containing
  "IBAN"; the closing date is the latest row's date (the report states no period end; no rows → no closing balance).
  A second current account in the same currency is not read (warning). Rows the Revolut CSV export leaves out for their
  state still get no per-row warning (as before).
- Trade Republic: amounts have up to 6 decimals in the file (`10.660000`); more than 2 significant decimals is a row
  error, as elsewhere. Card rows whose `name` equals the `description` (ignoring case) get no counterparty, so notes,
  rules and Jev don't see the merchant twice. Non-CASH, non-TRADING categories are skipped with "Not a cash movement".
- Statement IBAN on upload: when the account has none but another of the user's accounts has the statement's IBAN,
  nothing is saved and the warning names that account. The save runs in its own transaction
  (`AccountService.adoptIban`, `REQUIRES_NEW`, `update ... where iban is null`): losing a race with another upload or
  an account edit (the unique index) is the warning "The statement's IBAN … was not saved: it was set on this or
  another account meanwhile", never a failed upload. A saved IBAN stays even if the upload later fails.
- Kind suggestion order (`Suggester`): own account by IBAN → own account by name → rules (by the sign's kind; a rule
  with a kind matches only that kind) → statement hint TRANSFER or top-up words (TRANSFER, no account) → history →
  the sign. So a rule the user saved (e.g. "remember" on a Revolut top-up filed as income) beats the hint.
- Revolut report taxes and fees: checked against the balances. The balance before a row is the previous row's
  `Saldo`/`Balance` (the first row: the account summary's `Saldo di apertura`/`Opening balance`). previous + amount =
  balance → the amount is kept; previous + amount − taxes − fees = balance → they are subtracted; otherwise, or with
  no balance to check, they are subtracted with a warning.
- Revolut report amounts: any currency sign (`\p{Sc}`) and a currency written in 1–4 letters next to the number
  (`CHF`, `zł`, `kr.`) are stripped before parsing; longer words stay and make the row an error. Months also accept
  `sett` and `sept`.
- `MerchantCategories` lists about 225 common codes plus the airline (3000–3350), car rental (3351–3500) and hotel
  (3501–3999) ranges.

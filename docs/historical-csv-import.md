# Importing historical movements from a CSV

**Preferenze (⚙) → Dal foglio di calcolo → Movimenti** loads past income, expenses and transfers from any spreadsheet, once its
rows are arranged as below. The page offers an example file. It also reads one kind of Excel workbook, see [From an
Excel workbook](#from-an-excel-workbook).

## Columns

Found by their header (first ten rows, upper or lower case, any order). Other columns are ignored. Separator: comma or
semicolon.

| Italian          | English       | Required | Content                                                              |
| ---------------- | ------------- | -------- | -------------------------------------------------------------------- |
| `Data`           | `Date`        | yes      | `30/11/2026` (day first) or `2026-11-30`                             |
| `Importo`        | `Amount`      | yes      | `1.004,34`, `1,004.34` or `1004.34`, in EUR, at most two decimals (1) |
| `Da`             | `From`        | yes      | account the money leaves; empty cell for income                      |
| `A`              | `To`          | yes      | account the money reaches; empty cell for an expense                 |
| `Categoria`      | `Category`    | no       | category, with its emoji if you like (`🛒 Spesa`)                     |
| `Sottocategoria` | `Subcategory` | no       | subcategory of that category                                         |
| `Note`           | `Notes`       | no       | free text (`Nota`, `Descrizione` and `Description` work too)         |
| `Tag`            | `Tags`        | no       | one or more, separated by commas or semicolons                       |
| `Conteggia`      | `Counted`     | no       | `no` keeps an income or expense out of reports and budgets           |

(1) `1.500` is read as 1500. `1,500` is an error, because it could be either 1500 or 1.5.

## Rules

- `Da` and `A` decide the kind: both filled is a transfer, only `Da` an expense, only `A` an income. A minus sign in the
  amount is ignored, with a warning.
- Money given to someone who isn't one of your accounts: fill only `Da`, and write `no` in `Conteggia` if it should
  lower the balance without counting as spending.
- Account and category names match existing ones whatever their case. Missing ones are created: accounts in EUR, as cash
  when the name contains "contanti" or "cash", otherwise as checking accounts. An existing account in another currency
  is an error.
- The first pass only shows a preview. A row without a date, amount or account, or with a date that doesn't exist or a
  zero amount, or text that is too long (notes 255 characters, names 100, tags 50), is an error shown with its row number; nothing is imported until the file has no errors.
- Importing the same file again adds only new rows. A row whose date, amount, accounts, category or note changed
  counts as new. A change to only `Tag` or `Conteggia` is not picked up: edit the movement in the app. Movements entered
  by hand or through a bank import are not recognized.
- Opening balance of an account: `Saldo iniziale` (or `Opening balance`) in `Da`, the account in `A`, or the other way
  round when it was overdrawn. It becomes an adjustment, so it is neither income nor spending. One per account, and only
  on an account without movements: otherwise it is left out with a warning, because the balance would count twice. Without
  such rows, set each account's real balance afterwards (**Conti → ⋮ → Imposta saldo**).

API: `POST /api/import/sheet?dryRun=true|false` (`text/csv`, at most 5 MB), with an optional repeated `skipCategory`.

## From an Excel workbook

The page also takes an `.xlsx` with three sheets per year, hidden ones included. The browser turns it into the CSV above
(`frontend/src/utils/xlsx.ts` and `yearlyWorkbook.ts`) and sends that: the server never sees the workbook. The preview
offers the CSV for download, to correct it by hand and upload it instead.

| Sheet              | Columns, found by header (English or Italian)                                              | Becomes   |
| ------------------ | ------------------------------------------------------------------------------------------ | --------- |
| `Spese 2026`       | `Type`, `Amount`, `Paid with`, `Month`, `Day`; optional `Subcategory`                       | expenses  |
| `Entrate 2026`     | `From`, `Amount`, `To`, `Month`, `Day`; optional `Category`, `Subcategory`                  | income; `From` is the note |
| `Spostamenti 2026` | `From`, `Amount`, `To`, `Month`, `Day`                                                      | transfers |
| `2026`             | a header with the year, then one row per account (name, currency, balances) until `Total` | accounts  |

- The other columns with a header after `Day` are added to the note.
- The balance of each account in the first year's sheet, minus that year's movements, is its opening balance, dated the day
  before the first movement. At the end each account's balance is compared with the last year's sheet; a difference is a
  warning.
- A transfer to or from a name that isn't in the balances sheets changes the balance without counting as income or
  spending.
- A row without an amount, or with zero, is left out with a warning. A day the month doesn't have becomes its last day,
  with a warning. Anything else that can't be read stops the import.
- Names get a capital first letter, so `cibo fuori` and `Cibo fuori` are one category.

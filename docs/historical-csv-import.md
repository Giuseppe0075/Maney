# Importing historical movements from a CSV

**Altro → Importa → Movimenti storici (CSV)** loads past income, expenses and transfers from any spreadsheet, once its
rows are arranged as below. The page offers an example file.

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
- The file has no opening balances: set each account's real balance afterwards (**Conti → ⋮ → Imposta saldo**).

API: `POST /api/import/sheet?dryRun=true|false` (`text/csv`, at most 5 MB), with an optional repeated `skipCategory`.

# Importing the original spreadsheet

Maney replaces a Google Sheet ("Situazione Patrimoniale"). These steps bring its history in once. The tabs have
Italian names because the sheet does.

## Income and expenses

1. In Google Sheets open the **Log Entrate/Uscite** tab and choose File → Download → CSV.
2. In Maney open **Altro → Importa** (`/import`) and pick the file under **Movimenti storici (CSV)**: the tab already
   has the columns of the [general CSV format](historical-csv-import.md). Nothing is saved yet: you see how many
   movements would be imported, which accounts and categories would be created, the net change per account, and any
   row that must be fixed in the sheet first (shown with its row number).
3. Fix those rows, download again, then press **Importa**. The import is all-or-nothing, and importing the same file
   again only adds rows that are new.
4. The sheet has no opening balances: set each account's real balance once (**Conti → ⋮ → Imposta saldo**).
   Maney adds an adjustment for the difference.

## Investment transactions

1. Create the broker's cash account (EUR) in Maney first.
2. Download the **Log Transazioni** tab as CSV, open the "Investimenti (Log Transazioni)" section of the import page,
   pick the cash account and the file. The preview shows the trades, the instruments that will be added to your list
   (found by ISIN) and the resulting positions. Every sell gets a warning: the sheet has no withheld taxes, so check its
   amount.
3. Press **Importa**. Same rules as above: all-or-nothing, re-imports only add new rows.

## Storico Patrimonio

The **Storico Patrimonio** tab, downloaded as CSV, gives the month-end totals Maney keeps to compare with its own
figures on the dashboard. Instrument prices are not taken from it: they come from the market data sources.

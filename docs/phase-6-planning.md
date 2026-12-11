# Phase 6: recurring transactions, budgets, allocation goals (design and contract)

Goal: the planning side of the sheet and of the owner's head. Three features:
- recurring movements that Maney proposes when they are due;
- monthly budgets per category with progress;
- a target asset allocation with the drift and where to put the next contribution.

## Packages and ownership

| Package | Owns | Depends on |
|---|---|---|
| `planning` (new) | Recurring templates and occurrences, budgets, allocation targets | `ledger` (creates transactions through `TransactionService`), `reporting` (cash-flow and net-worth figures), `investments` (holdings) |

## Recurring transactions

- **`recurring_template`** (user_id, name, kind `EXPENSE`|`INCOME`|`TRANSFER`, amount, account_id,
  to_account_id for transfers, category_id, note, tags, schedule, start_on, end_on nullable, next_due_on,
  auto_post boolean, active).
  - `schedule`: `MONTHLY` (day of month 1–31, clamped to the month's last day), `WEEKLY` (day of week), `YEARLY`
    (month + day), or `EVERY_N_MONTHS` (n, day).
  - Amounts are fixed. A variable one (a utility bill) is proposed with the last amount and edited on confirmation.
- **Due items:** `GET /api/recurring/due` lists every occurrence with a due date ≤ today that hasn't been handled,
  oldest first. It is computed from `next_due_on` and catches up over months the app wasn't opened.
  - `POST /api/recurring/due/{templateId}/{date}/confirm` with optional overrides (amount, date, account, note)
    creates the transaction, linked through `import_key = "recurring|<templateId>|<date>"`, and advances
    `next_due_on`.
  - `.../skip` advances without a transaction.
  - Confirming twice is idempotent: the import_key is unique per user.
- **`auto_post = true`:** due occurrences are created automatically the first time the app is opened on or after the
  due date (on demand, like prices; no background scheduler). They show in "registrati automaticamente" with an undo.
- CRUD: `GET/POST/PUT/DELETE /api/recurring`. Deleting a template keeps the transactions it created.
- **UI:**
  - a "In scadenza" card on the dashboard, with one-tap confirm or skip and edit before confirming;
  - a page listing the templates and their next dates;
  - "rendi ricorrente" on a transaction pre-fills a template from it.

## Budgets

- **`budget`** (user_id, category_id (a parent category), amount per month, from_month, to_month nullable,
  rollover boolean).
- `GET /api/budgets/progress?month=2026-12` → per budget: budget, spent (from counted expenses of the category and
  its subcategories in that month, the same figures as `/reports/cash-flow`), remaining, pct, projected (spent /
  elapsed days × days in month), and status `OK`|`WARNING` (≥ 80%, or projected > budget)|`OVER`.
  - With rollover, last month's unspent (or overspent) amount carries into this month's budget.
- A "totale" budget across all expenses is allowed (category null).
- CRUD: `GET/POST/PUT/DELETE /api/budgets`.
- **UI:** the budgets page with progress bars per category for the selected month, plus a dashboard card with the
  three budgets closest to their limit.

## Allocation goals

- **`allocation_target`** (user_id, key, target_pct): key = an asset class (`EQUITY`, `BOND`, `COMMODITY`,
  `MONEY_MARKET`, `OTHER`) or `instrument:<id>` for instrument-level targets. Targets of one level sum to 100%
  (validated). There is also an optional `liquidity_target` amount (EUR to keep as cash).
- `GET /api/allocation` returns:
  - the current weights of the invested part (from holdings), target, drift (current − target, in points and EUR);
  - **"next contribution" suggestion:** given `?amount=500`, how to split it across instruments or classes to get as
    close to the targets as possible without selling (fill the most underweight first). It works on classes or on
    instruments, depending on the targets' level.
  - rebalancing amounts if the user were to sell (informational, with the estimated tax on realized gains at 26% or
    12.5%).
- **UI:** allocation page with target vs current bars, drift, and the contribution calculator. A card shows the drift
  beyond ±5 points.

## Tests

- **Schedules:** month-end clamping (31 → Feb 28/29), catch-up of several missed months, end date, idempotent confirm,
  auto-post on first open, skip.
- **Budgets:** spent figures equal the cash-flow report, rollover, warning and projection rules.
- **Allocation:** target sums validated, drift math, the contribution split never selling and summing to the amount,
  instrument vs class level.
- User isolation everywhere.

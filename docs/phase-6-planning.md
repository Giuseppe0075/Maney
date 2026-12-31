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

## Clarifications (decided while building the backend)

Schema: `V9__planning.sql` (V6–V8 are reserved for other branches). Package `planning`. Every endpoint is under `/api`,
scoped to the logged-in user (another user's template or budget is a 404) and 401 without a session. "Today" is the
date in Europe/Rome.

### Recurring

**Templates** (`GET/POST/PUT/DELETE /api/recurring`, `GET /api/recurring/{id}`)
- Request: `{name, kind, amount, accountId, toAccountId, categoryId, note, tags, schedule, dayOfMonth, dayOfWeek,
  month, intervalMonths, startOn, endOn, autoPost, active}`.
  - `kind` is `EXPENSE`, `INCOME` or `TRANSFER`. `accountId` is the source of expenses and transfers and the destination
    of incomes; `toAccountId` is only for transfers. The accounts must fit the kind exactly as for
    `/api/transactions` (same check), otherwise 400.
  - `dayOfWeek` is `MONDAY`…`SUNDAY`. MONTHLY needs `dayOfMonth`; WEEKLY `dayOfWeek`; YEARLY `month` + `dayOfMonth`
    (Feb 29 allowed, Feb 30 is a 400); EVERY_N_MONTHS `intervalMonths` (1–120) + `dayOfMonth`. Fields the type does
    not use are stored as null.
  - EVERY_N_MONTHS counts from the month of `startOn`: months start, start + n, start + 2n… on the (clamped) day; a
    first date before `startOn` is skipped.
  - `autoPost`/`active` keep their value when null (false/true on create).
- Response: the request fields plus `id`, `currency` (the account's) and `nextDueOn` (null when no occurrence is left
  before `endOn`). List order: next due first, finished templates last.
- Deleting a template keeps its transactions; deleting its category sets the template's category to null. An account
  used by a template cannot be deleted (generic 409 from the foreign key) even if it has no transactions.

**Occurrences**
- Handled occurrences are rows of `recurring_occurrence (template_id, due_on, status
  CONFIRMED|SKIPPED|AUTO_POSTED|PAUSED, transaction_id)`, unique per (template, date). An occurrence is due when its date is ≤ today and it has no row.
  `next_due_on` is the oldest occurrence without a row, so confirming out of order works (the older one stays due).
- Deleting a recorded transaction sets the row's `transaction_id` to null: the occurrence stays handled and is never
  proposed or auto-posted again. To redo it, the user adds the transaction by hand.
- `import_key = "recurring|<templateId>|<due date>"` (at most 40 characters, so no hashing: the column is 64). The key
  keeps the due date even when the confirmation overrides the date. In `/api/transactions` these show
  `recurring: true` and `imported: false` (`imported` is for file imports: the sheet, bank CSVs).
- Planning 400/409s carry an error `code` (table in docs/phase-2-frontend.md). Template problems found by the ledger's
  own checks (e.g. a transfer without `toAccountId`, the same account twice) keep the ledger's code-less detail.
- **Template changes** apply from the next unhandled occurrence on: handled ones stay, and a due occurrence that is not
  on the new schedule is no longer proposed. Moving `startOn` later skips the occurrences before it.
- **Pausing** (`active: false`) stores `paused_on` = today; nothing is due or auto-posted while paused, and confirm/skip
  answer 409. **Reactivating** drops only what fell while paused: the unhandled occurrences after `paused_on` and before
  today get a `PAUSED` row (no transaction). Those already due on or before `paused_on` stay due, and today's is due.
  A template created with `active: false` counts as paused on its creation day. Confirming a `PAUSED` occurrence is a
  409; skipping it returns it (status `PAUSED`).

**`GET /api/recurring/due`** → `{ date, autoPosted: [ {templateId, name, dueOn, transactionId, kind, amount,
currency} ], due: [ {templateId, name, kind, dueOn, amount, currency, accountId, toAccountId, categoryId, note, tags,
autoPost, problem} ] }`
- Only active templates. First the due occurrences of auto-post templates are created (dated on the due date); then
  the remaining ones are listed, oldest first (ties by template id).
- `autoPosted` lists only what this call created; the next call returns it empty.
- An auto-post occurrence whose transaction would be invalid (e.g. the accounts no longer fit the kind) is not posted:
  it is listed in `due` with `problem` set.
- At most 500 occurrences per template per call (a template with a very old `startOn` catches up over several calls).

**`POST /api/recurring/due/{templateId}/{date}/confirm`** (body optional: `{amount, date, accountId, note}`) and
**`.../skip`** → `200 {templateId, dueOn, status, transactionId, nextDueOn}`
- The overrides default to the template's values (`accountId` replaces the template's `accountId`, `note` null keeps
  the template's). The transaction gets the template's kind, category and tags and is counted like any income/expense.
- Idempotent: confirming an occurrence already confirmed or auto-posted returns its row (with `transactionId` null if
  the user deleted the transaction) and creates nothing; skipping a skipped one returns it.
- 409: confirming a skipped or `PAUSED` occurrence, skipping a recorded one, a paused template, or a date before
  `nextDueOn` that has no row (dropped by a schedule change).
- 404: the template does not fall on that date (not on its schedule, before `startOn` or after `endOn`).
- Future occurrences can be confirmed or skipped in advance.

**Concurrency**: due, confirm, skip and template changes take a per-user transaction-scoped advisory lock
(`PlanningLock`: `pg_advisory_xact_lock(bigint)`, separate from the trades' two-int locks), so simultaneous calls run
one after the other and the second sees what the first posted. The unique (template, date) row and the unique import
key back it up. Budget create/update (overlap check) and `PUT /allocation/targets` (delete-then-insert) take the same
lock.

### Budgets

**CRUD** (`GET/POST/PUT/DELETE /api/budgets`, `GET /api/budgets/{id}`)
- Request `{categoryId, amount, fromMonth, toMonth, rollover}`; months `yyyy-MM`; `categoryId` null = total budget;
  `rollover` keeps its value when null (false on create). Amounts are EUR.
- `categoryId` must be one of the user's categories (else 404) and a top-level one (else 400).
- Two budgets of the same category (or two total budgets) cannot cover the same month: 409. Changing the amount from a
  given month means closing the old budget (`toMonth`) and adding a new one.
- Deleting a category deletes its budgets.
- Response `{id, categoryId, categoryName, categoryEmoji, amount, currency, fromMonth, toMonth, rollover}`; the total
  budget first, then by category name.

**`GET /api/budgets/progress?month=2026-12`** (default: the current month; malformed → 400) →
`{ month, currency, daysInMonth, elapsedDays, budgets: [ {budgetId, categoryId, name, emoji, amount, carriedOver,
budget, spent, remaining, pct, projected, status} ] }`
- Only the budgets covering the month; the total budget first, then by name.
- `spent` is computed by `CashFlowService` itself: the category's `EXPENSE` cell of `/reports/cash-flow` for that
  month, negated. It includes its subcategories; incomes on the category, refunds included, don't lower it. For the
  total budget it is the month's `totals.expense`, negated. A category that was later made a subcategory uses its
  subcategory row.
- `carriedOver` (rollover only): chained from the budget's first month, each month passing on budget − spent
  (negative when overspent), at most 120 months back. `budget` = `amount` + `carriedOver`.
  - Only complete months pass on what they actually spent. Viewing a future month, the current month passes on
    budget − `projected` (its spend so far would understate it), and the months between the current one and the
    viewed one, not started yet, pass the carry on unchanged (as if each spent exactly `amount`), even if some
    movement is already dated in them. Viewing the current or a past month is unaffected.
- `pct` is a fraction with 4 decimals like the reports (0.8 = 80%), null when `budget` ≤ 0.
- `elapsedDays`: all days for a past month, today's day for the current month, 0 for a future month. `projected` =
  spent / elapsedDays × daysInMonth for the current month, = spent otherwise.
- `status`: `OVER` if spent > budget; else `WARNING` if pct ≥ 0.80 or projected > budget; else `OK`.

### Allocation

**`GET /api/allocation/targets`** → `{level, targets: [ {key, instrumentId, name, targetPct} ], liquidityTarget}`;
**`PUT /api/allocation/targets`** with `{targets: [ {key, targetPct} ], liquidityTarget}` replaces the whole set
(there is no per-target CRUD).
- Keys: asset classes (case-insensitive, stored upper-case) or `instrument:<id>` of a catalog instrument (it need not
  be held yet). All keys of the set must be of one level; duplicates, unknown keys or instruments, mixed levels, or a
  sum farther than 0.01 from 100 → 400. `targetPct` is > 0, ≤ 100, at most 4 decimals.
- An empty list clears the targets (`level` null). `liquidityTarget` (EUR, ≥ 0) is cleared when null.
- Targets are not removed when an instrument is deleted from the catalog: such a target keeps `name: null`.

**`GET /api/allocation?amount=500`** → `{ currency, refreshing, level, invested, missingPrices, liquidity: {current,
target, available}, contributionAmount, items: [ {key, instrumentId, name, value, currentPct, targetPct, driftPct,
driftAmount, contribution, afterPct, rebalanceAmount, rebalanceTax} ], rebalancing: {buys, sells, estimatedTax} }`
- It triggers the on-demand price refresh like `/holdings`. Values are `/holdings` market values (latest quotes).
- **Positions without a price** are counted in `missingPrices` and mark their line `missingPrice: true` (each item has
  the flag). Such a line's `value` counts only its priced positions and its `currentPct`, `driftPct` and `driftAmount`
  are null. While any position lacks a price the totals are wrong, so the advice would be too (e.g. the contribution
  going to a line already held, sells of the others): `contribution`, `afterPct`, `rebalanceAmount`, `rebalanceTax`
  are null on every line, and `contributionAmount` and `rebalancing` are null. Priced lines keep `currentPct` (over
  the priced total), `targetPct` and drift.
- Percentages are **percent values with 2 decimals** (like the targets), not fractions.
- `items`: every target, plus what is held without a target (priced or not) (target 0, so it shows as overweight and gets no
  contribution). Sorted by target descending, then value. Instrument level lists instruments; class level, classes.
- `liquidity.current` is today's liquidity (`NetWorthService.liquidityAt`, all accounts, null without an FX rate);
  `available` = current − target. Liquidity is not part of the weights.
- **Contribution** (`amount` > 0, at most 2 decimals, else 400): the lines with the lowest value/target ratio are raised
  together to a common level until the money runs out (water-filling), so nothing is ever sold and the most
  underweight is filled first. Shares are rounded down to the cent and the remainder goes to the largest share, so they
  sum exactly to `amount`. Without targets (or without `amount`), `contributionAmount` and the contribution fields are
  null.
- **Rebalancing** (informational): `rebalanceAmount` = invested × target − value (+ buy, − sell). A class's sell is
  spread over its instruments by value; each realizes sold × (value − cost) / value. The gains and losses of all the
  sells are taxed together by the Italian rules of the holdings' estimate (docs/phase-3-investments.md, "Estimated
  tax"): a fund's gain alone at its `tax_rate` (26% or 12.5%), ETC/share gains after the losses the other sells
  realize. Fees are ignored.
- Without targets: `level` is `ASSET_CLASS`, items show the current weights only, `rebalancing` is null.

### Open points
- "Rendi ricorrente" (pre-fill a template from a transaction) is frontend-only: it maps a `TransactionResponse` to a
  template request, no new endpoint.

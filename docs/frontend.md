# Frontend

A from-scratch rewrite of the Mantine frontend: same API, same data, other screens. Three questions, one page each, and
what is set up sits next to what it is for.

| Section          | Pages                                                              |
|------------------|--------------------------------------------------------------------|
| Patrimonio       | overview (chart, recap, projection), accounts, other assets        |
| Entrate e uscite | overview by year or month, budgets, recurring, import, categories and rules |
| Investimenti     | overview (value or gain, positions, trades, analysis, targets), instruments, one page per instrument |
| Preferences      | language, theme, user data, import of past movements               |

## How it is built

- `src/app`: the shell, the addresses (`paths.ts`), the "add" sheet, search. `data-room` on `<html>` gives each section
  its colour (`styles.css`).
- `src/data`: every read is a TanStack Query hook. After a write, `useChanged()` reads everything again.
- `src/ui`: the controls, on Base UI. `src/charts`: pieces shared by the charts, which are drawn with d3's math and React.
- `src/utils`: pure logic with tests. Money, numbers and dates only through `format.ts`.

## Rules worth knowing

- **Hidden amounts** are replaced in `format.ts`. A control that would give a figure away by its position or its value
  read aloud must be concealed too (`Slider`). Prices of instruments and percentages stay visible: they are not personal.
- **Where the app was left** (`utils/lastView.ts`): opening `/` goes back to the last page, view and period. "This month"
  and "this year" are remembered as such, so they follow the calendar. It is forgotten on logout, or when someone else
  logs in on the same browser.
- **Fixed costs** (`utils/flows.ts`) are found, not declared: the same note about a month apart at the same price, which
  may have changed once. So fuel, which costs something else each time, is not one.
- **Projection**: arithmetic on the user's own assumptions, kept on the server (`/api/projection-plan`), 7% growth a year
  until they say otherwise.
- **The imported sheet's months** (`utils/worth.ts`): those before the first month with money in an
  account (`accountsFrom`) are the net worth chart's past, paler, and the projection's, even when investments go further back. Later ones are only compared, never mixed with Maney's. The recap doesn't use them.
- **The river** of income and spending (`utils/river.ts`) is to scale. A source too thin to write on has its name under it.

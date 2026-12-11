# Phase 2: frontend (design)

Goal: make Maney pleasant to use every day on the phone and the laptop, so the Google Form and the sheet can go.
- A real UI kit.
- Italian and English.
- An installable app (PWA).
- A quick-add that takes a few seconds.
- Screens for everything the API already does: transactions, categories, tags, accounts and balances.

This phase changes the frontend only. The API from Phases 1 and 3 is already there, and its shapes are in the
controllers and DTOs, `docs/phase-3-investments.md`, and `src/types/`. If a screen needs an endpoint that doesn't
exist, write it down in "Backend gaps" below instead of working around it.

## Stack

- **Mantine** (current major: `@mantine/core`, `@mantine/hooks`, `@mantine/dates`, `@mantine/notifications`,
  `@mantine/form`), with `@tabler/icons-react`.
  - The light/dark scheme follows the system, with a toggle in the header. It replaces `context/ThemeContext`.
  - Remove the hand-written CSS files once nothing uses them.
- **i18n:** `i18next` + `react-i18next`.
  - Locale files `src/i18n/it.json` and `src/i18n/en.json`. Italian is the default; the choice is saved in
    `localStorage` and switchable from the header.
  - Every user-visible string goes through `t()`.
  - Numbers, money and dates are formatted with `Intl` for the active language (`it-IT` / `en-GB`). Money is always
    EUR unless an account or quote says otherwise. Keep `utils/format.ts` as the one place for this.
  - Category names come from the user's data and are not translated.
- **PWA:** `vite-plugin-pwa`.
  - A manifest with name "Maney", icons (192, 512, maskable, apple-touch) and theme colour.
  - Auto-update with a "new version available" notification.
  - Precache the app shell only, and never cache `/api/*` (the data must always be live). Offline, show a clear
    "you are offline" state.
  - Works when added to the iPhone home screen, safe areas included.
- **Routing:** keep react-router. Use an `AppShell` with a navbar on desktop and a bottom tab bar on mobile:
  Dashboard (the Investments page until Phase 4 adds the dashboard), Movimenti, Investimenti, Conti, Altro (import,
  instruments, categories and tags, other assets, settings).
  - Unauthenticated routes: login and register.
  - A 401 anywhere → `/login` (existing rule).

## Screens

1. **Quick-add** (the most important one): a big "+" button, floating on mobile and in the header on desktop, opens a
   modal (a full-screen sheet on mobile).
   - Type (expense, the default / income / transfer).
   - Amount: autofocused, numeric keypad on mobile, comma or point accepted.
   - Category: a grid of the user's categories with emojis, then subcategories. The most used categories come first,
     based on the last 90 days of transactions.
   - Account: defaults to the last one used, remembered in `localStorage`. A transfer picks from/to.
   - Date (today by default, quick chips for "ieri"), note and tags (autocomplete from `/api/tags`).
   - Saving shows a toast with "Annulla" (delete the transaction just created) and keeps the modal open for another
     entry if the user ticks "aggiungi un altro".
   - Keyboard: Enter saves, Esc closes.
   - The whole flow should take under 10 seconds for a typical expense.
2. **Movimenti:** a transaction list grouped by day, with infinite scroll or pages over `GET /api/transactions`.
   - Filters: period, account, category, tag, kind, text.
   - Each row shows the category emoji and name, note, account, signed amount (coloured) and tags.
   - Tap to edit in the same form as quick-add; delete with confirmation.
   - BUY/SELL rows are read-only, with a link to the Investments page, since the API refuses to edit them.
3. **Conti:** accounts with their balances and totals per type.
   - Create, edit, archive.
   - "Imposta saldo" (`POST /accounts/{id}/balance` with a date) explains that Maney adds an adjustment for the
     difference.
4. **Categorie e tag:** the category tree (parent → subcategories) with emoji picker, rename, move under another
   parent, delete. A 409 when in use is shown clearly. Tags: rename, delete.
5. **Existing pages:** move Investments, Instruments, Import, Accounts, Portfolio / other assets, Login and Register
   to Mantine and i18n, keeping their behaviour, including 60 s visible-tab polling and the 15-minute delay note.
6. **Impostazioni:** language, theme, logout, the logged-in email.

## Quality bar

- `npm run lint && npm run build` with no warnings.
- Usable at 375 px wide and on desktop.
- Every page has loading, empty and error states.
- Forms show the API's RFC 9457 field errors next to the fields.
- No new HTTP outside `src/api/` (`client.ts` rules).
- Accessible: labels on inputs, focus visible, colour is never the only signal.

## Backend gaps

Write here anything a screen needs that the API doesn't offer yet. The tech lead decides.

Found while building Phase 2 (the frontend degrades gracefully for each one today):

1. **Error messages are English-only and have no machine-readable code.** RFC 9457 `detail` and `fieldErrors` carry
   English sentences ("Name already in use", "must be greater than 0"). The UI shows them as they are. For the
   409s it can tell apart (duplicate name, category in use or with subcategories, account with transactions,
   trade rows) it shows its own Italian/English text, guessing from the request it made. A stable `code` property on
   problems (for example `category.in-use`, `account.has-transactions`) would let every message be translated.
2. **Generated notes are English.** The adjustment that `POST /accounts/{id}/balance` creates gets the note
   "Balance set to 1234.56", which the Movimenti list shows to an Italian user. Either store no note (the UI already
   labels the row "Rettifica") or let the client send one.
3. **No category usage endpoint.** Quick-add orders categories by use in the last 90 days, computed client-side from a
   single `GET /api/transactions?from=<90 days ago>&size=200` page (the maximum page size), cached for five minutes.
   A heavy user with more than 200 movements in 90 days gets the ranking of the most recent 200 only. A
   `GET /api/categories/usage?days=90` returning `{categoryId, count}` would be exact and lighter.
4. **No way to empty a category before deleting it.** Delete returns 409 while transactions use the category, so the
   user has to re-categorise them one by one. A "move all transactions to category X" (or a `replacementId` on
   delete) would close that loop.
5. **BUY/SELL rows don't say which trade they belong to.** `TransactionResponse` has no trade id, so the read-only row
   in Movimenti can only link to the Investments page, not to the trade itself.
6. **Totals per period.** Movimenti shows a daily net computed from the rows that are loaded (pages of 50). Period
   totals (income, expense, net for the current filter) need a summary endpoint; that belongs with Phase 4
   reporting.
7. Minor: `manifest.webmanifest` is served as `application/octet-stream`. Browsers accept it, but a MIME mapping to
   `application/manifest+json` in Spring is the correct type.

## Decisions taken while building it

- **Routes** are English and flat: `/` (Dashboard), `/transactions`, `/investments`, `/accounts`, `/more`,
  `/categories`, `/import`, `/instruments`, `/other-assets`, `/other-assets/:id`, `/settings`. The old `/user/*` paths redirect.
  Not `/assets`: the backend serves the hashed build files there, so a reload of that path would never reach the SPA.
- **Dashboard** is the holdings overview (positions and totals, polled every 60 s); Investimenti is the same plus the
  trade list and the "new trade" form. Phase 4 replaces the dashboard.
- **Updates prompt instead of reloading on their own** (`registerType: 'prompt'`): a silent reload could lose a
  half-typed quick-add. The "new version" notification stays until the user presses "Aggiorna"; the app also checks
  for a new version every hour while open.
- **Reference data** (accounts, categories, tags) is loaded once by the app layout and shared through a context;
  screens that change it call `changed()`, which also refreshes balances and the quick-add ranking.
- **Amounts** are typed in a text field and parsed by `parseDecimal`, which accepts `12,50`, `12.50` and
  `1.234,56`: the last separator is the decimal one. Money shows the thousands separator in both languages.
- **The emoji picker** is a small built-in grid plus a free text field, not a dependency.
- **Icons** are committed PNGs drawn by `frontend/scripts/generate-icons.mjs` (no dependencies, no network). Run
  `node scripts/generate-icons.mjs` from `frontend/` to redraw them after changing the colour or the glyph.
- **The colour-scheme bootstrap** lives in `public/color-scheme.js`, not inline in `index.html`, because the
  backend's Content-Security-Policy (`default-src 'self'`) blocks inline scripts.

## First deploy

Needs the owner's VPS and Tailscale, so it isn't part of the build. The README's deploy section stays the guide.
Check that the production image (`docker build -f backend/Dockerfile .`) builds with the new frontend.

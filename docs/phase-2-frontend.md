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

## First deploy

Needs the owner's VPS and Tailscale, so it isn't part of the build. The README's deploy section stays the guide.
Check that the production image (`docker build -f backend/Dockerfile .`) builds with the new frontend.

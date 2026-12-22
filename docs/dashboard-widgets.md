# Customizable dashboard (widgets)

> The frontend no longer has a dashboard: see [frontend.md](frontend.md). `/api/dashboard/layout` and the saved layouts
> are still there, unused.

The owner wants to arrange the Dashboard without asking for code changes: every block becomes a widget that can be
dragged, resized, removed and added again from a catalog. The layout is saved per user, so it follows them across
devices.

Branch `feature/dashboard-widgets`, stacked on `feature/google-finance-prices` (PR #30). Reviewed by the code-reviewer
agent before implementation. Its findings are folded in below, and the "Review decisions" section lists them.

## What the user sees

- Until the user customizes it, the Dashboard shows the **default layout**: the current blocks in the current order.
- A **"Personalizza"** button in the page header enters edit mode. In edit mode:
  - each widget header shows a drag handle, a remove (✕) button, and a ⚙ menu if the widget has settings. On a
    desktop the widget also has a resize corner;
  - **"Aggiungi widget"** opens a drawer with the catalog: name, one-line description and an Add button. A widget that
    can appear only once is disabled when it is already on the page;
  - **"Annulla"** discards the changes and **"Salva"** saves them;
  - **"Ripristina predefinita"** asks for confirmation, then deletes the saved layout at once (`DELETE`) and leaves edit
    mode. From then on the user follows the default layout, including widgets added to it later.
- Outside edit mode nothing moves, so scrolling on a phone never drags a widget.
- **"In scadenza"** (`DueCard`) stays pinned above the grid and is not a widget. It is an action list that hides itself
  when empty, and a hole in the grid would be worse.
- A widget that has nothing to show never hides itself, because that would leave a gap. It shows a short message
  instead:
  - budgets: "no budgets" with a link;
  - drift: "everything is within ±5 points" as good news, or a missing-prices message;
  - history: the existing empty state.

## Grid

- Library: **react-grid-layout 2.x, with the v2 API** (not `react-grid-layout/legacy`):
  - `Responsive` with `width` from `useContainerWidth`;
  - `dragConfig={{ enabled: editing, handle: '.widget-handle' }}`;
  - `resizeConfig={{ enabled: editing }}`.
- `react-grid-layout/css/styles.css` is imported in `DashboardGrid.tsx`, so it lands in the lazily loaded dashboard
  chunk.
- **Breakpoints are measured on the grid container**, not the viewport, because the navbar and padding take room:
  - `{ lg: 900, sm: 500, xs: 0 }` px;
  - columns `{ lg: 12, sm: 6, xs: 1 }`;
  - row height 40 px, margin 16 px.
- **`xs` (phones) is not a grid.** Widgets render in a plain `Stack` at their natural height, so there are no small
  boxes that scroll inside the page:
  - the order comes from the `lg` layout (by `y`, then `x`), or from the saved `xs` order once the user has changed it
    on a phone;
  - edit mode on a phone offers add, remove, settings and ↑/↓ buttons, which store the `xs` order (`x = 0`, `w = 1`,
    `y = index`).
- **Only the breakpoints the user actually edited are saved:**
  - for `lg` and `sm`, the page tracks `onDragStop`/`onResizeStop` together with the current breakpoint; for `xs`, the
    ↑/↓ buttons;
  - an edited breakpoint is merged into the saved ones; the others stay derived. So later desktop edits still reach a
    tablet the user never arranged;
  - grid items are stripped down to `{ i, x, y, w, h }`;
  - `onLayoutChange` is ignored outside edit mode, and the compaction the library runs on mount does not mark the draft
    as changed.
- On `lg`/`sm` widgets have a grid height. Their body is a flex column with `min-height: 0`:
  - charts take a `height` prop and fill the body. Their pages keep today's fixed heights;
  - taller content (tables, lists) scrolls inside the body.
- Responsive layouts inside bodies use Mantine's container queries (`SimpleGrid type="container"`), so they follow the
  widget's width rather than the window's.
- **CSS overrides** (a small `dashboard.module.css`):
  - the resize handle is always visible in edit mode and larger on touch screens;
  - the drag handle has `touch-action: none`;
  - the placeholder uses the theme's primary colour at low opacity instead of the library's red.

## Widget catalog (v1)

| type | content | needs | single |
|---|---|---|---|
| `netWorth` | Total net worth, net of tax, quote age; missing-prices warning | netWorth | yes |
| `liquidity` | Liquidity tile | netWorth | yes |
| `investments` | Investments tile with unrealized gain | netWorth | yes |
| `otherAssets` | Other assets tile | netWorth | yes |
| `allocation` | Allocation bar + list | netWorth | yes |
| `performance` | Returns 1D/1M/YTD/ALL | performance | yes |
| `budgets` | Budgets closest to the limit | (own load) | yes |
| `allocationDrift` | Allocation drift beyond ±5 points | (own load) | yes |
| `netWorthHistory` | Month-end chart with its own range control; partial/estimated/other-assets footnotes | history, netWorth | yes |
| `monthTable` | Month-end table with the sheet's figures, with its own range control | history | yes |
| `portfolioValue` | Portfolio value over time (range control in the header) | performance (`quotesAt`) | yes |
| `breakdown` | Exposure donut + table for one dimension (setting); classifying stays on Investments (link) | exposure | no |
| `gainBreakdown` | Gain composition | performance | yes |
| `cashFlow` | Income vs expenses, last 12 months | (own load) | yes |

`breakdown` can appear several times, one per dimension, which is what its setting is for.

The **default layout** uses stable ids equal to the type name (`netWorth`, `allocation`, …) and reproduces today's
order. Two differences from today:
- `budgets` and `allocationDrift` now show a short message where today they would hide;
- the tiles on a phone are one per row instead of two.

## Code layout (frontend)

```
src/types/dashboard.ts                  WidgetType, WidgetInstance, GridItem, DashboardLayout, Breakpoint
src/api/dashboard.ts                    get(): DashboardLayout | null, save(layout), reset()
src/utils/dashboardLayout.ts (+ test)   pure: defaultLayout(), sanitize(), addWidget(), removeWidget(), moveInStack(),
                                        stackOrder(), mergeEdited()
src/components/SectionCard.tsx          shared card: title, header actions, optional "details" link, body
src/context/sectionChrome.ts            context + hook: lets WidgetFrame render SectionCard as a widget
src/context/dashboardData.ts            context + hook useDashboardData()
src/components/dashboard/
    DashboardDataProvider.tsx           loads the shared sources (below)
    catalog.ts                          React-free metadata per type (single, size, settings); drawer order
    registry.tsx                        maps each type to its adapter component
    WidgetFrame.tsx                     provides the chrome context (handle, remove, ⚙, useId title id, fill height)
    DashboardGrid.tsx                   Responsive grid (lg/sm) or Stack (xs), edit flags, edited-breakpoint tracking
    AddWidgetDrawer.tsx                 the catalog drawer
    widgets/                            adapters: read useDashboardData() and render the existing components
src/components/reports/IncomeExpenseChart.tsx   moved out of ReportsPage (already content-only)
src/pages/DashboardPage.tsx             loads the layout, owns edit mode / draft / save / reset
```

Context and hooks go in `.ts` files and providers and components in `.tsx` files, as `context/data.ts` already does,
so `react-refresh/only-export-components` stays clean.

### SectionCard: how the components stay whole

Today the blocks are `Card`s with a title row that holds their controls: the range `SegmentedControl` of the history
and of the value-over-time chart, the dimension control of `Breakdowns`, the "Dettagli" links. They move to one shared
component:

```tsx
<SectionCard title={t('...')} actions={<SegmentedControl …/>} link={{ to, label }}>
    {body}
</SectionCard>
```

On normal pages `SectionCard` renders today's `Card` + `Title order={2} size="h4"` + actions + link. Inside a
`WidgetFrame`, it reads the chrome context and renders the same header plus the edit controls (handle, ✕, ⚙). It then
fills the grid cell with a scrolling body. The title id comes from `useId`, so several instances never share an id.
The components don't know whether they are on the dashboard: Investments and Reports look exactly as today.

### WidgetDefinition

```ts
interface WidgetDefinition {
    type: WidgetType;
    titleKey: string;                    // i18n, also used in the catalog
    descriptionKey: string;              // i18n, catalog
    single: boolean;                     // at most one instance
    size: { w: number; h: number; minW: number; minH: number }; // lg columns / rows; sm scales them to 6 columns
    settings?: { key: string; labelKey: string; options: { value: string; labelKey: string }[] }[];
    Widget: ComponentType<{ settings: Record<string, string> }>; // adapter in widgets/
}
```

To add a widget later (as implemented):
1. Add its type to `WIDGET_TYPES` in `types/dashboard.ts`.
2. Add its entry in `components/dashboard/catalog.ts` (React-free: `single`, `size`, `settings`). Its position there is
   its place in the "Aggiungi widget" drawer.
3. Write the component, or reuse one that renders a `SectionCard` (charts inside a `ChartArea`), and a small adapter in
   `widgets/` that reads `useDashboardData()`. Map the type to the adapter in `registry.tsx`.
4. Add `dashboard.widgets.<type>.title` and `.description` to both `it.json` and `en.json`.
5. If it should appear by default, add it to `defaultLayout()`. Users who saved a layout get it from the catalog.

TypeScript fails the build until both the catalog and the registry have every type. If it needs a shared source,
add it to `DashboardDataProvider`, mounted only when a widget needs it, like the history and exposure loaders.

The backend does not change, because it does not know widget types.

### Data

`DashboardDataProvider` exposes `{ version, netWorth, performance, history, exposure }`:
- `netWorth: Polled<NetWorth>` and `performance: Polled<Performance>` are polled every 60 s while the page is visible,
  and reloaded on `version`. The dashboard already does this today, so no conditional hooks are added.
- `history` is loaded once (`useLoad`) and reloaded on `version`, as today.
- `exposure` is loaded only while the layout has a `breakdown` widget, by an inner provider component that is
  mounted conditionally. It is reloaded when `performance.now` changes. Several `breakdown` widgets share this one
  request.

Each adapter reads what it needs and passes the props the components already take: `version`,
`quotesAt = performance.now`, `Polled<Performance>`. Every widget shows its own loading and error state, so the page no
longer waits for net worth as a whole.

### Reusing the existing components

- **Dashboard parts** move to `components/dashboard/parts/`: `Headline` split into four widgets, `Allocation`,
  `PerformanceCard`, `HistoryChart`, `MonthTable`. They are used only on the dashboard.
- **`PlanningSummary`** is split into `BudgetsCard` and `DriftCard`. They render a `SectionCard` and show a message when
  they have nothing to say.
- **`PortfolioAnalysis`**:
  - `ValueOverTime`, `GainBreakdownCard` and `Breakdowns` are exported and render a `SectionCard`;
  - in `Breakdowns`, `dimension` becomes a controlled prop and the exposure data comes in as a prop. On Investments,
    `PortfolioAnalysis` keeps the dimension `SegmentedControl`;
  - the dashboard widget shows only the donut and the table, plus a link to Investments.
- **`IncomeExpenseChart`** moves to `components/reports/` with a `height` prop.

### Layout model and sanitizing

```ts
interface DashboardLayout {
    widgets: { id: string; type: WidgetType; settings?: Record<string, string> }[];
    layouts: Partial<Record<'lg' | 'sm' | 'xs', { i: string; x: number; y: number; w: number; h: number }[]>>;
}
```

`sanitize` runs on every load, so a saved layout never breaks the page after the catalog changes:
- it drops unknown types, duplicate ids, extra instances of `single` widgets, grid items with no widget, and unknown
  setting values;
- it places widgets that have no `lg` item at the bottom;
- it clamps sizes to the minimums and to the column count.

New instances get `crypto.randomUUID()` ids. Default widgets use their type name as id.

## Backend

- `V12__dashboard_layout.sql`: `dashboard_layout(user_id bigint primary key, layout jsonb not null, updated_at
  timestamptz not null, constraint fk_dashboard_layout_user foreign key (user_id) references app_user (id))`. There is
  no cascade, as in the other tables.
- Package `dashboard` (`controller/`, `service/`, `dto/`, `model/`):
  - `GET /dashboard/layout`: always 200 with `{ "layout": … }`, where `layout` is null when never saved. This follows
    `GET /allocation/targets`;
  - `PUT /dashboard/layout`: upsert, keyed by user id like `AllocationSetting`; returns `{ "layout": … }`;
  - `DELETE /dashboard/layout`: back to the default, 204.
- The request DTOs are typed records validated with container-element constraints, in the style of
  `AllocationTargetsRequest`:
  - `widgets`:
    - `@NotNull @Size(max = 50) List<@NotNull @Valid Widget>`;
    - `id` `@Pattern("[A-Za-z0-9_-]{1,64}")`;
    - `type` `@Pattern("[A-Za-z0-9]{1,40}")`;
    - `settings` `@Size(max = 10) Map<@Pattern("[A-Za-z0-9]{1,40}") String, @NotNull @Size(max = 100) String>`.
  - `layouts`:
    - `@NotNull @Size(max = 3) Map<@Pattern("lg|sm|xs") String, @NotNull @Size(max = 50) List<@NotNull @Valid GridItem>>`;
    - `GridItem` fields are boxed `Integer` with `@NotNull @Min @Max`: `x`, `y` 0–1000; `w` 1–12; `h` 1–100;
    - `i` uses the same pattern as the widget id.
  - Cross-field rules are checked in the service and throw `BadRequestException`: every `i` must name a widget, and
    widget ids must be unique.
- The entity stores the layout record as `@JdbcTypeCode(SqlTypes.JSON)`, like `BankMapping`.
- **`DashboardDataCleaner`** (`@Order(UserDataCleaner.FEATURE_ORDER)`): "Cancella tutti i miei dati" also resets the
  layout. The dialog already promises that everything the user set goes, and other per-user settings
  (`allocation_setting`, `bank_mapping`) go too.
- Integration test `DashboardLayoutIntegrationTest`:
  - null before saving; save and read back; replace; reset;
  - users don't see each other's layouts;
  - validation 400s: an `md` breakpoint, an `i` naming no widget, duplicate ids, 51 widgets, `w` = 13, a missing `x`;
  - the wipe resets the layout.

## Review decisions

Every finding from the review was accepted:
- section card with header actions (1);
- analysis widgets fed from the shared performance (2);
- container breakpoints and the v2 API (3);
- only edited breakpoints saved (4);
- `xs` as a natural-height stack, container queries, chart `height` props (5);
- touch CSS (6);
- shared exposure and `useId` (7);
- two history widgets, each with its own range (8);
- no conditional polling (9);
- a cleaner for the wipe (10);
- validation details (11);
- reset as an immediate `DELETE`, stable default ids (12);
- all the nits: no cascade, 200 with a null layout, `.ts`/`.tsx` split, CSS imported in the grid, honest "differences
  from today".

## Out of scope

- Several dashboards or pages.
- Sharing layouts between users.
- Widgets on other pages.
- Free-form widgets (custom formulas).
- Per-widget date ranges saved in the layout. The inline range controls stay transient.

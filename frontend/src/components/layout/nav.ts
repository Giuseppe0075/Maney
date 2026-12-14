import {
    IconArrowsExchange,
    IconBuildingBank,
    IconCreditCard,
    IconCategory,
    IconChartLine,
    IconChartPie,
    IconDots,
    IconFileImport,
    IconHome,
    IconPigMoney,
    IconRepeat,
    IconReportAnalytics,
    IconSettings,
    IconTrendingUp,
    IconWallet,
    type Icon,
} from '@tabler/icons-react';

export type NavKey =
    | 'dashboard'
    | 'reports'
    | 'transactions'
    | 'investments'
    | 'accounts'
    | 'more'
    | 'import'
    | 'bankImport'
    | 'instruments'
    | 'categories'
    | 'assets'
    | 'settings'
    | 'recurring'
    | 'budgets'
    | 'allocation';

export interface NavItem {
    key: NavKey;
    path: string;
    icon: Icon;
    /** Also active on these path prefixes. */
    alsoActiveOn?: string[];
}

export const PATHS = {
    dashboard: '/',
    reports: '/reports',
    transactions: '/transactions',
    investments: '/investments',
    accounts: '/accounts',
    more: '/more',
    import: '/import',
    bankImport: '/bank-import',
    instruments: '/instruments',
    categories: '/categories',
    // Not /assets: the backend serves Vite's hashed files there, so a reload would never reach the SPA.
    assets: '/other-assets',
    settings: '/settings',
    recurring: '/recurring',
    budgets: '/budgets',
    allocation: '/allocation',
} as const satisfies Record<NavKey, string>;

const item = (key: NavKey, icon: Icon, alsoActiveOn?: string[]): NavItem => ({
    key,
    path: PATHS[key],
    icon,
    alsoActiveOn,
});

const REPORTS = item('reports', IconReportAnalytics);

/** Phase 6 planning pages, after Reports. */
const PLANNING_ITEMS: NavItem[] = [
    item('recurring', IconRepeat),
    item('budgets', IconPigMoney),
    item('allocation', IconChartPie),
];

/** The pages behind "Altro" on mobile (the tab bar is full): Reports first, then planning. */
export const MORE_ITEMS: NavItem[] = [
    REPORTS,
    ...PLANNING_ITEMS,
    item('import', IconFileImport),
    item('bankImport', IconCreditCard),
    item('instruments', IconChartLine),
    item('categories', IconCategory),
    item('assets', IconBuildingBank),
    item('settings', IconSettings),
];

export type TabKey = Extract<NavKey, 'dashboard' | 'transactions' | 'investments' | 'accounts' | 'more'>;

const tab = (key: TabKey, icon: Icon, alsoActiveOn?: string[]) => ({ ...item(key, icon, alsoActiveOn), key });

/** The bottom tab bar on mobile (its labels are the short ones in nav.tabs: five fit in 375 px). */
export const TAB_ITEMS = [
    tab('dashboard', IconHome),
    tab('transactions', IconArrowsExchange),
    tab('investments', IconTrendingUp),
    tab('accounts', IconWallet),
    tab('more', IconDots, MORE_ITEMS.map(i => i.path)),
];

/** The navbar on desktop: the main pages with Reports after the dashboard, then the ones under "Altro". */
export const NAVBAR_MAIN: NavItem[] = TAB_ITEMS.filter(i => i.key !== 'more').flatMap(i =>
    i.key === 'dashboard' ? [i, REPORTS] : [i],
);
export const NAVBAR_MORE: NavItem[] = MORE_ITEMS.filter(i => i.key !== 'reports');

export function isActive(item: NavItem, pathname: string): boolean {
    const matches = (path: string) => (path === '/' ? pathname === '/' : pathname === path || pathname.startsWith(`${path}/`));
    return matches(item.path) || (item.alsoActiveOn ?? []).some(matches);
}

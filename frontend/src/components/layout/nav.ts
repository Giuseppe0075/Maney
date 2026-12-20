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
    IconSettings,
    IconTrendingUp,
    IconWallet,
    type Icon,
} from '@tabler/icons-react';

export type NavKey =
    | 'dashboard'
    | 'transactions'
    | 'investments'
    | 'liquidity'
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
    transactions: '/transactions',
    investments: '/investments',
    liquidity: '/liquidity',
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

/** Phase 6 planning pages, first under "Altro". */
const PLANNING_ITEMS: NavItem[] = [
    item('recurring', IconRepeat),
    item('budgets', IconPigMoney),
    item('allocation', IconChartPie),
];

/** The pages behind "Altro" on mobile (the tab bar is full): planning first. */
export const MORE_ITEMS: NavItem[] = [
    ...PLANNING_ITEMS,
    item('import', IconFileImport),
    item('bankImport', IconCreditCard),
    item('instruments', IconChartLine),
    item('categories', IconCategory),
    item('assets', IconBuildingBank),
    item('settings', IconSettings),
];

export type TabKey = Extract<NavKey, 'dashboard' | 'transactions' | 'investments' | 'liquidity' | 'more'>;

const tab = (key: TabKey, icon: Icon, alsoActiveOn?: string[]) => ({ ...item(key, icon, alsoActiveOn), key });

/** The bottom tab bar on mobile (its labels are the short ones in nav.tabs: five fit in 375 px). */
export const TAB_ITEMS = [
    tab('dashboard', IconHome),
    tab('transactions', IconArrowsExchange),
    tab('investments', IconTrendingUp),
    tab('liquidity', IconWallet),
    tab('more', IconDots, MORE_ITEMS.map(i => i.path)),
];

/** The navbar on desktop: the tab bar's pages, then the ones under "Altro". */
export const NAVBAR_MAIN: NavItem[] = TAB_ITEMS.filter(i => i.key !== 'more');
export const NAVBAR_MORE: NavItem[] = MORE_ITEMS;

export function isActive(item: NavItem, pathname: string): boolean {
    const matches = (path: string) => (path === '/' ? pathname === '/' : pathname === path || pathname.startsWith(`${path}/`));
    return matches(item.path) || (item.alsoActiveOn ?? []).some(matches);
}

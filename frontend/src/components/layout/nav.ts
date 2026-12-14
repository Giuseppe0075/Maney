import {
    IconArrowsExchange,
    IconBuildingBank,
    IconCategory,
    IconChartLine,
    IconDots,
    IconFileImport,
    IconHome,
    IconSettings,
    IconTrendingUp,
    IconWallet,
    type Icon,
} from '@tabler/icons-react';

export type NavKey =
    | 'dashboard'
    | 'transactions'
    | 'investments'
    | 'accounts'
    | 'more'
    | 'import'
    | 'instruments'
    | 'categories'
    | 'assets'
    | 'settings';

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
    accounts: '/accounts',
    more: '/more',
    import: '/import',
    instruments: '/instruments',
    categories: '/categories',
    // Not /assets: the backend serves Vite's hashed files there, so a reload would never reach the SPA.
    assets: '/other-assets',
    settings: '/settings',
} as const satisfies Record<NavKey, string>;

const item = (key: NavKey, icon: Icon, alsoActiveOn?: string[]): NavItem => ({
    key,
    path: PATHS[key],
    icon,
    alsoActiveOn,
});

/** The pages behind "Altro" on mobile. */
export const MORE_ITEMS: NavItem[] = [
    item('import', IconFileImport),
    item('instruments', IconChartLine),
    item('categories', IconCategory),
    item('assets', IconBuildingBank),
    item('settings', IconSettings),
];

/** The bottom tab bar on mobile. */
export const TAB_ITEMS: NavItem[] = [
    item('dashboard', IconHome),
    item('transactions', IconArrowsExchange),
    item('investments', IconTrendingUp),
    item('accounts', IconWallet),
    item('more', IconDots, MORE_ITEMS.map(i => i.path)),
];

/** The navbar on desktop: the main pages, then the ones under "Altro". */
export const NAVBAR_MAIN: NavItem[] = TAB_ITEMS.filter(i => i.key !== 'more');
export const NAVBAR_MORE: NavItem[] = MORE_ITEMS;

export function isActive(item: NavItem, pathname: string): boolean {
    const matches = (path: string) => (path === '/' ? pathname === '/' : pathname === path || pathname.startsWith(`${path}/`));
    return matches(item.path) || (item.alsoActiveOn ?? []).some(matches);
}

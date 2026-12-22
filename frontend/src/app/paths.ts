export const PATHS = {
    worth: '/',
    flows: '/money',
    invest: '/investments',
    manage: '/manage',
    accounts: '/manage/accounts',
    recurring: '/manage/recurring',
    budgets: '/manage/budgets',
    categories: '/manage/categories',
    rules: '/manage/rules',
    instruments: '/manage/instruments',
    assets: '/manage/assets',
    import: '/manage/import',
    history: '/manage/history',
    settings: '/manage/settings',
} as const;

/** The four questions the app answers; each has its colour (styles.css) and its place in the navigation. */
export type Room = 'worth' | 'flows' | 'invest' | 'manage';

export const ROOMS: readonly { room: Room; path: string }[] = [
    { room: 'worth', path: PATHS.worth },
    { room: 'flows', path: PATHS.flows },
    { room: 'invest', path: PATHS.invest },
    { room: 'manage', path: PATHS.manage },
];

export const roomOf = (pathname: string): Room =>
    ROOMS.find(({ path }) => path !== '/' && (pathname === path || pathname.startsWith(`${path}/`)))?.room ?? 'worth';

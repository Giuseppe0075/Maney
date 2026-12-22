export const PATHS = {
    worth: '/',
    accounts: '/accounts',
    // Not /assets: the backend serves Vite's hashed files there, so a reload would never reach the app.
    assets: '/other-assets',
    flows: '/money',
    budgets: '/money/budgets',
    recurring: '/money/recurring',
    import: '/money/import',
    categories: '/money/categories',
    invest: '/investments',
    instruments: '/investments/instruments',
    settings: '/settings',
    history: '/settings/history',
} as const;

export type Place = keyof typeof PATHS;

/** The three questions the app answers, and the preferences; each has its colour (styles.css). */
export type Room = 'worth' | 'flows' | 'invest' | 'settings';

/** The rooms of the navigation; the preferences have their own button. */
export const ROOMS = ['worth', 'flows', 'invest'] as const satisfies readonly Room[];

/** The pages of each room, the first one being the room itself. What is set up sits next to what it is for. */
export const PLACES: Record<Room, readonly Place[]> = {
    worth: ['worth', 'accounts', 'assets'],
    flows: ['flows', 'budgets', 'recurring', 'import', 'categories'],
    invest: ['invest', 'instruments'],
    settings: ['settings', 'history'],
};

const within = (path: string, pathname: string) => pathname === path || (path !== '/' && pathname.startsWith(`${path}/`));

export const roomOf = (pathname: string): Room => (['flows', 'invest', 'settings'] as const).find(room => within(PATHS[room], pathname)) ?? 'worth';

/** Whether an address is a page of the app: one of the places, an instrument or an import. */
export const isPage = (pathname: string) => (Object.values(PATHS) as string[]).includes(pathname) || /^\/(investments|money\/import)\/\d+$/.test(pathname);

/** The page of the room an address belongs to: the most precise one, so an import being reviewed is still "import". */
export const placeOf = (pathname: string): Place => {
    const places = PLACES[roomOf(pathname)];
    return places.slice(1).find(place => within(PATHS[place], pathname)) ?? places[0];
};

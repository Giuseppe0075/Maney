/** Where the app was left, so that it opens there the next time. */
import { isPage, PATHS, placeOf, roomOf } from '../app/paths';
import { isPeriod, isYear, type Period } from './flows';
import { readStorage, writeStorage } from './storage';

/** A period as it is remembered: "year" and "month" are the current ones, whenever they are read again. */
export const storedPeriod = (period: Period, currentMonth: string): string =>
    period === currentMonth ? 'month' : period === currentMonth.slice(0, 4) ? 'year' : period;

export function restoredPeriod(stored: string | null, currentMonth: string): Period {
    if (stored === 'month') return currentMonth;
    return isPeriod(stored) && stored <= currentMonth ? stored : currentMonth.slice(0, 4);
}

/** The address of "Entrate e uscite" for a period; the current year is the page's own default. */
export const flowsPath = (period: Period, currentMonth: string) => (isYear(period) && currentMonth.startsWith(period) ? PATHS.flows : `${PATHS.flows}?p=${period}`);

/** What stays of the view of "Entrate e uscite": a search and a picked day were for that moment. */
const KEPT = ['category', 'account', 'kind', 'tag'];

/**
 * The address to remember for a page, null for those nobody wants to start from (the preferences, a wrong address). Only "Entrate e
 * uscite" keeps its view in the address; its period is stored apart by {@link storedPeriod}.
 */
export function addressToKeep(pathname: string, search: string): string | null {
    if (!isPage(pathname) || roomOf(pathname) === 'settings') return null;
    // A review ends: its list is still there the next time.
    if (placeOf(pathname) === 'import') return PATHS.import;
    if (pathname !== PATHS.flows) return pathname;
    const all = new URLSearchParams(search);
    const kept = new URLSearchParams(KEPT.flatMap(key => (all.get(key) ? [[key, all.get(key)!]] : [])));
    return kept.size > 0 ? `${pathname}?${kept}` : pathname;
}

/** The address to open, given what was kept. Null when there is nothing (or nothing of this app) to go back to. */
export function addressToOpen(kept: string | null, period: string | null, currentMonth: string): string | null {
    if (!kept || !/^\/(?!\/)/.test(kept) || kept === PATHS.worth) return null;
    const [pathname, search = ''] = kept.split('?');
    if (placeOf(pathname) !== 'flows') return pathname;
    const [, own] = flowsPath(restoredPeriod(period, currentMonth), currentMonth).split('?');
    const both = [own, search].filter(Boolean).join('&');
    return both ? `${pathname}?${both}` : pathname;
}

const ADDRESS_KEY = 'maney.last.address';
const FLOWS_PERIOD_KEY = 'maney.last.flowsPeriod';

export function rememberAddress(pathname: string, search: string, currentMonth: string) {
    const address = addressToKeep(pathname, search);
    if (address) writeStorage(ADDRESS_KEY, address);
    if (pathname !== PATHS.flows) return;
    const period = new URLSearchParams(search).get('p');
    writeStorage(FLOWS_PERIOD_KEY, isPeriod(period) ? storedPeriod(period, currentMonth) : 'year');
}
export const rememberedFlowsPeriod = (currentMonth: string) => restoredPeriod(readStorage(FLOWS_PERIOD_KEY), currentMonth);
const OWNER_KEY = 'maney.last.user';
/** Remembered choices that name something of the user's: the page, and the account used last in each form. */
const PERSONAL_KEYS = [ADDRESS_KEY, FLOWS_PERIOD_KEY, 'maney.quickAdd.account', 'maney.quickAdd.transferTo', 'maney.bankImport.account'];

/** Call as soon as it is known who is logged in: what someone else left on this browser is forgotten. True if so. */
export function claimBrowser(userId: number): boolean {
    const owner = readStorage(OWNER_KEY);
    const other = owner !== null && owner !== String(userId);
    if (other) PERSONAL_KEYS.forEach(key => writeStorage(key, null));
    writeStorage(OWNER_KEY, String(userId));
    return other;
}

/** On logout, and when the remembered page turns out to be gone: the app opens on the first page. */
export const forgetAddress = () => {
    writeStorage(ADDRESS_KEY, null);
    writeStorage(FLOWS_PERIOD_KEY, null);
};

/** Where to go back to, null for the first page. */
export const lastAddress = (currentMonth: string) => addressToOpen(readStorage(ADDRESS_KEY), readStorage(FLOWS_PERIOD_KEY), currentMonth);

/**
 * Before the router reads the address: opening the app at its front door goes back to the page it was left on. A
 * reload stays where it is, and any other address (a link, a bookmark, a shared file) is respected.
 */
export function openLastAddress(currentMonth: string) {
    const [entry] = performance.getEntriesByType('navigation') as PerformanceNavigationTiming[];
    if (window.location.pathname !== PATHS.worth || (entry && entry.type !== 'navigate')) return;
    const address = lastAddress(currentMonth);
    if (address) window.history.replaceState(null, '', address);
}

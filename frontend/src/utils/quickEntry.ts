/** Reads a movement typed on one line: "12,50 pizza ieri", "+80 rimborso 3/12". */
import { addDays, parseDecimal, MONEY_DECIMALS, type AppLocale } from './format';

export interface QuickEntry {
    kind: 'EXPENSE' | 'INCOME';
    amount: number;
    note: string;
    date: string;
}

const TODAY = new Set(['oggi', 'today']);
const YESTERDAY = new Set(['ieri', 'yesterday']);
const DAY_BEFORE = new Set(['altroieri', "l'altroieri"]);

/** "3/12" or "3/12/2026" (day first, as in both languages of the app); the latest such date not after today. */
function readDate(word: string, todayIso: string): string | null {
    const match = /^(\d{1,2})\/(\d{1,2})(?:\/(\d{4}))?$/.exec(word);
    if (!match) return null;
    const [, d, m, y] = match;
    const iso = (year: number) => `${year}-${m.padStart(2, '0')}-${d.padStart(2, '0')}`;
    const year = Number(todayIso.slice(0, 4));
    const candidate = y ? iso(Number(y)) : iso(year) > todayIso ? iso(year - 1) : iso(year);
    const parsed = new Date(`${candidate}T00:00:00Z`);
    return !Number.isNaN(parsed.getTime()) && parsed.toISOString().slice(0, 10) === candidate ? candidate : null;
}

/**
 * The movement in a line of text, or null when it has no amount. The first word that reads as an amount is the amount
 * (a plus sign makes it an income), a word for a day is the date, the rest is the note.
 */
export function parseQuickEntry(text: string, locale: AppLocale, todayIso: string): QuickEntry | null {
    const words = text.trim().split(/\s+/).filter(word => word !== '€');
    let amount: number | null = null;
    let kind: QuickEntry['kind'] = 'EXPENSE';
    let date: string | null = null;
    const note: string[] = [];
    for (const word of words) {
        const lower = word.toLowerCase();
        if (amount == null) {
            const bare = word.replace(/€/g, '');
            const signed = /^[+-]/.test(bare) ? bare.slice(1) : bare;
            const { value } = parseDecimal(signed, locale, MONEY_DECIMALS);
            if (value != null && value > 0) {
                amount = value;
                if (bare.startsWith('+')) kind = 'INCOME';
                continue;
            }
        }
        const day: string | null = date != null ? null : TODAY.has(lower) ? todayIso : YESTERDAY.has(lower) ? addDays(todayIso, -1) : DAY_BEFORE.has(lower) ? addDays(todayIso, -2) : readDate(lower, todayIso);
        if (day) date = day;
        else note.push(word);
    }
    return amount == null ? null : { kind, amount, note: note.join(' '), date: date ?? todayIso };
}

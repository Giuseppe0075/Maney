/**
 * Turns a household workbook kept by year into the movements of the general CSV (docs/historical-csv-import.md,
 * "From an Excel workbook"): sheets "Spese 2026", "Entrate 2026" and "Spostamenti 2026" list the movements, the sheet
 * "2026" the accounts with their balances.
 */
import type { SheetRowCells, WorkbookSheet } from './xlsx';

/** A row of the general CSV. `from`/`to` are account names, or OPENING for an account's opening balance. */
export interface CsvMovement {
    /** ISO date. */
    date: string;
    cents: number;
    from: string;
    to: string;
    category: string;
    subcategory: string;
    note: string;
    /** False keeps it out of income and expenses. */
    counted: boolean;
}

export const OPENING = Symbol('opening balance');

export interface Place {
    sheet: string;
    row: number;
}

/** Something to tell the user about the workbook: a row that stops the import, or one read with a doubt. */
export type WorkbookIssue =
    | { error: true; kind: 'amount' | 'date' | 'account' | 'category' | 'currency'; at: Place }
    | { error: false; kind: 'noAmount' | 'zero'; at: Place }
    | { error: false; kind: 'day'; at: Place; date: string }
    | { error: false; kind: 'outside'; name: string; count: number }
    | { error: false; kind: 'balance'; account: string; year: number; sheetCents: number; cents: number };

export interface ConvertedWorkbook {
    movements: (Omit<CsvMovement, 'from' | 'to'> & { from: string | typeof OPENING; to: string | typeof OPENING })[];
    /** Where each movement comes from, in the same order; null for the opening balances. */
    places: (Place | null)[];
    openings: { account: string; cents: number }[];
    issues: WorkbookIssue[];
}

const KINDS = { spese: 'expense', entrate: 'income', spostamenti: 'transfer' } as const;
type Kind = (typeof KINDS)[keyof typeof KINDS];

const MOVEMENTS_SHEET = /^(spese|entrate|spostamenti)\s+(\d{4})$/i;
const BALANCES_SHEET = /^\d{4}$/;
const MAX_NOTE = 255;

// The headers each column answers to, lower case.
const AMOUNT = ['amount', 'importo'];
const MONTH = ['month', 'mese'];
const DAY = ['day', 'giorno'];
const FROM = ['from', 'da'];
const TO = ['to', 'a'];
const TYPE = ['type', 'tipo'];
const PAID_WITH = ['paid with', 'pagato con', 'conto'];
const CATEGORY = ['category', 'categoria'];
const SUBCATEGORY = ['subcategory', 'sottocategoria'];

const text = (value: string | number | undefined) => (value == null ? '' : String(value).trim().replace(/\s+/g, ' '));
/** "cibo fuori" and "Cibo fuori" are written alike; the rest of the name stays as the user wrote it. */
const capitalized = (name: string) => name.charAt(0).toLocaleUpperCase('it') + name.slice(1);
const same = (a: string, b: string) => a.toLocaleLowerCase('it') === b.toLocaleLowerCase('it');
const pad = (n: number) => String(n).padStart(2, '0');
const columnNumber = (letters: string) => [...letters].reduce((n, c) => n * 26 + c.charCodeAt(0) - 64, 0);

function columnsOf(row: SheetRowCells) {
    const headers = Object.entries(row.cells).map(([column, value]) => ({ column, name: text(value).toLowerCase() }));
    return {
        find: (names: string[]) => headers.find(h => names.includes(h.name))?.column,
        after: (column: string) => headers.filter(h => columnNumber(h.column) > columnNumber(column)),
    };
}

interface Table {
    kind: Kind;
    year: number;
    sheet: string;
    rows: SheetRowCells[];
    columns: { amount: string; month: string; day: string; first: string; account: string; category?: string; subcategory?: string; notes: string[] };
}

/** The list of movements in a sheet, under the header row that names its columns; null without one. */
function tableOf(sheet: WorkbookSheet): Table | null {
    const [, name, year] = MOVEMENTS_SHEET.exec(sheet.name.trim()) ?? [];
    if (!name) return null;
    const kind = KINDS[name.toLowerCase() as keyof typeof KINDS];
    for (const [i, row] of sheet.rows.entries()) {
        const { find, after } = columnsOf(row);
        const [amount, month, day] = [find(AMOUNT), find(MONTH), find(DAY)];
        const [first, account] = kind === 'expense' ? [find([...TYPE, ...CATEGORY]), find(PAID_WITH)] : [find(FROM), find(TO)];
        if (!amount || !month || !day || !first || !account) continue;
        const category = kind === 'income' ? find(CATEGORY) : undefined;
        const subcategory = kind === 'transfer' ? undefined : find(SUBCATEGORY);
        const notes = after(day)
            .map(h => h.column)
            .filter(column => ![category, subcategory, first, account, amount, month].includes(column));
        return { kind, year: Number(year), sheet: sheet.name.trim(), rows: sheet.rows.slice(i + 1), columns: { amount, month, day, first, account, category, subcategory, notes } };
    }
    return null;
}

interface Balance {
    account: string;
    year: number;
    /** At the end of the year, or the latest one of the year in progress; null when the sheet shows none. */
    cents: number | null;
}

/** The accounts of a "2026" sheet: the rows with a currency above "Total", under a header holding the year itself. */
function balancesOf(sheet: WorkbookSheet, issues: WorkbookIssue[]): Balance[] {
    if (!BALANCES_SHEET.test(sheet.name.trim())) return [];
    const year = Number(sheet.name);
    const start = sheet.rows.findIndex(row => Object.values(row.cells).some(v => Number(v) === year));
    const closing = start < 0 ? undefined : Object.entries(sheet.rows[start].cells).find(([, v]) => Number(v) === year)?.[0];
    if (!closing) return [];
    const balances: Balance[] = [];
    for (const { row, cells } of sheet.rows.slice(start + 1)) {
        if (/^total[ei]?$/i.test(text(cells.A))) break;
        const currency = text(cells.B);
        if (!cells.A || !/^[A-Z]{3}$/.test(currency)) continue;
        if (currency !== 'EUR') issues.push({ error: true, kind: 'currency', at: { sheet: sheet.name.trim(), row } });
        const value = cells[closing];
        balances.push({ account: capitalized(text(cells.A)), year, cents: typeof value === 'number' ? Math.round(value * 100) : null });
    }
    return balances;
}

/** The workbook as movements, oldest year first; null when it has none of the sheets it is made of. */
export function convertYearlyWorkbook(sheets: WorkbookSheet[]): ConvertedWorkbook | null {
    const tables = sheets
        .map(tableOf)
        .filter(table => table !== null)
        .sort((a, b) => a.year - b.year);
    if (tables.length === 0) return null;
    const issues: WorkbookIssue[] = [];
    const balances = sheets.flatMap(sheet => balancesOf(sheet, issues)).sort((a, b) => a.year - b.year);
    const accounts = [...new Set(balances.map(b => b.account))];
    /** Without a balances sheet every name is taken for an account. */
    const isMine = (name: string) => accounts.length === 0 || accounts.some(a => same(a, name));
    const accountName = (name: string) => accounts.find(a => same(a, name)) ?? capitalized(name);

    const movements: ConvertedWorkbook['movements'] = [];
    const places: ConvertedWorkbook['places'] = [];
    const outside = new Map<string, number>();
    for (const { kind, year, sheet, rows, columns } of tables) {
        for (const { row, cells } of rows) {
            const at = { sheet, row };
            const [first, account] = [text(cells[columns.first]), text(cells[columns.account])];
            const amount = cells[columns.amount];
            if (!first && !account && amount == null) continue;
            const [month, day] = [Number(cells[columns.month]), Number(cells[columns.day])];
            if (amount == null) {
                issues.push({ error: false, kind: 'noAmount', at });
                continue;
            }
            const cents = typeof amount === 'number' ? Math.round(amount * 100) : NaN;
            if (cents === 0) {
                issues.push({ error: false, kind: 'zero', at });
                continue;
            }
            if (!(cents > 0)) {
                issues.push({ error: true, kind: 'amount', at });
                continue;
            }
            if (!Number.isInteger(month) || month < 1 || month > 12 || !Number.isInteger(day) || day < 1 || day > 31) {
                issues.push({ error: true, kind: 'date', at });
                continue;
            }
            if (!account || (kind === 'transfer' && !first)) {
                issues.push({ error: true, kind: 'account', at });
                continue;
            }
            if (kind === 'expense' && !first) {
                issues.push({ error: true, kind: 'category', at });
                continue;
            }
            const lastDay = new Date(Date.UTC(year, month, 0)).getUTCDate();
            const date = `${year}-${pad(month)}-${pad(Math.min(day, lastDay))}`;
            if (day > lastDay) issues.push({ error: false, kind: 'day', at, date });

            const notes = columns.notes.map(column => text(cells[column]));
            const subcategory = columns.subcategory ? capitalized(text(cells[columns.subcategory])) : '';
            const movement = { date, cents, from: '', to: '', category: '', subcategory, counted: true };
            if (kind === 'expense') {
                movement.from = accountName(account);
                movement.category = capitalized(first);
            } else if (kind === 'income') {
                movement.to = accountName(account);
                movement.category = columns.category ? capitalized(text(cells[columns.category])) : '';
                notes.unshift(first);
            } else {
                // Money to or from someone who isn't an account changes the balance, and is no expense nor income.
                const strangers = [first, account].filter(name => !isMine(name));
                if (strangers.length === 2 || same(first, account)) {
                    issues.push({ error: true, kind: 'account', at });
                    continue;
                }
                movement.from = isMine(first) ? accountName(first) : '';
                movement.to = isMine(account) ? accountName(account) : '';
                movement.counted = strangers.length === 0;
                strangers.forEach(name => outside.set(capitalized(name), (outside.get(capitalized(name)) ?? 0) + 1));
                notes.unshift(...strangers.map(capitalized));
            }
            movements.push({ ...movement, note: notes.filter(Boolean).join(' · ').slice(0, MAX_NOTE) });
            places.push(at);
        }
    }
    outside.forEach((count, name) => issues.push({ error: false, kind: 'outside', name, count }));

    /** What the movements up to the end of a year add to an account. */
    const added = (account: string, year: number) => movements.filter(m => Number(m.date.slice(0, 4)) <= year).reduce((sum, m) => sum + (m.to === account ? m.cents : 0) - (m.from === account ? m.cents : 0), 0);
    // The accounts of the first year start from whatever its movements don't explain; those of later years from zero.
    const openings = balances
        .filter(b => b.year === balances[0].year && b.cents != null)
        .map(b => ({ account: b.account, cents: b.cents! - added(b.account, b.year) }))
        .filter(o => o.cents !== 0);
    for (const account of accounts) {
        const last = balances.filter(b => b.account === account && b.cents != null).at(-1);
        if (!last) continue;
        const cents = (openings.find(o => o.account === account)?.cents ?? 0) + added(account, last.year);
        if (cents !== last.cents) issues.push({ error: false, kind: 'balance', account, year: last.year, sheetCents: last.cents!, cents });
    }
    if (openings.length > 0 && movements.length > 0) {
        const firstDate = movements.reduce((min, m) => (m.date < min ? m.date : min), movements[0].date);
        const date = new Date(Date.parse(firstDate) - 86_400_000).toISOString().slice(0, 10);
        movements.unshift(
            ...openings.map(({ account, cents }) => ({ date, cents: Math.abs(cents), from: cents > 0 ? OPENING : account, to: cents > 0 ? account : OPENING, category: '', subcategory: '', note: '', counted: true }) as const),
        );
        places.unshift(...openings.map(() => null));
    }
    return { movements, places, openings, issues };
}

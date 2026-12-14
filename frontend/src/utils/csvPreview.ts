/**
 * Reading a bank CSV in the browser, only to preview it and help the user map its columns (the server does the real
 * parsing). It follows the server's reading: UTF-8, else Windows-1252; a BOM is dropped; blank lines are ignored, so
 * the header row counts records, not lines; quotes as in RFC 4180 (a quoted field may hold the delimiter, a newline
 * and doubled quotes).
 */
import type { MappingSettings } from '../types/bankImport';

const BOM = '﻿';

/** Windows-1252 bytes 0x80..0x9F (some runtimes decode "windows-1252" as Latin-1, which leaves them as controls). */
const CP1252_HIGH =
    '€\u0081‚ƒ„…†‡ˆ‰Š‹Œ\u008dŽ\u008f\u0090‘’“”•–—˜™š›œ\u009džŸ';

/** The file's text: UTF-8 when it is valid UTF-8, otherwise Windows-1252 (older Italian bank exports). */
export function decodeCsv(bytes: ArrayBuffer | Uint8Array): string {
    let text: string;
    try {
        text = new TextDecoder('utf-8', { fatal: true }).decode(bytes);
    } catch {
        text = new TextDecoder('windows-1252')
            .decode(bytes)
            .replace(/[\u0080-\u009f]/g, c => CP1252_HIGH[c.charCodeAt(0) - 0x80]);
    }
    return text.startsWith(BOM) ? text.slice(1) : text;
}

/**
 * Splits CSV text into records of fields. Blank lines are skipped. Stops after `maxRecords` records when given.
 * Lenient where a strict parser would fail (text after a closing quote is kept), since this is only a preview.
 */
export function parseCsv(text: string, delimiter: string, maxRecords = Infinity): string[][] {
    const source = text.startsWith(BOM) ? text.slice(1) : text;
    const records: string[][] = [];
    let record: string[] = [];
    let field = '';
    let quoted = false;
    let fieldStarted = false; // the current line has content (so it is not a blank line)
    let i = 0;
    const endRecord = () => {
        if (fieldStarted || record.length > 0) {
            record.push(field);
            records.push(record);
        }
        record = [];
        field = '';
        fieldStarted = false;
    };
    while (i < source.length && records.length < maxRecords) {
        const c = source[i];
        if (quoted) {
            if (c === '"') {
                if (source[i + 1] === '"') {
                    field += '"';
                    i += 2;
                    continue;
                }
                quoted = false;
            } else {
                field += c;
            }
            i++;
            continue;
        }
        if (c === '"' && field === '') {
            quoted = true;
            fieldStarted = true;
        } else if (c === delimiter) {
            record.push(field);
            field = '';
            fieldStarted = true;
        } else if (c === '\r' || c === '\n') {
            if (c === '\r' && source[i + 1] === '\n') i++;
            endRecord();
        } else {
            field += c;
            fieldStarted = true;
        }
        i++;
    }
    if (records.length < maxRecords) endRecord();
    return records;
}

export const DELIMITERS = [',', ';', '\t', '|'] as const;

/** The delimiter that splits the first lines into the most columns, consistently; a comma when none does. */
export function guessDelimiter(text: string): string {
    let best = ',';
    let bestScore = 0;
    for (const delimiter of DELIMITERS) {
        const records = parseCsv(text, delimiter, 15);
        if (records.length === 0) continue;
        const counts = records.map(r => r.length);
        const modal = mode(counts);
        if (modal < 2) continue;
        // Columns times the share of records that have that many: a preamble line or two barely lowers it.
        const score = modal * (counts.filter(c => c === modal).length / counts.length);
        if (score > bestScore) {
            best = delimiter;
            bestScore = score;
        }
    }
    return best;
}

function mode(values: number[]): number {
    const counts = new Map<number, number>();
    let best = 0;
    let bestCount = 0;
    for (const v of values) {
        const n = (counts.get(v) ?? 0) + 1;
        counts.set(v, n);
        if (n > bestCount || (n === bestCount && v > best)) {
            best = v;
            bestCount = n;
        }
    }
    return best;
}

const AMOUNT_LIKE = /^[-+(]?\s*[€$£]?\s*-?\d[\d.,' ]*\)?\s*[-€]?$/;
const DATE_LIKE = /^\d{1,4}[-/.]\d{1,2}[-/.]\d{1,4}/;

const looksLikeData = (cell: string) => AMOUNT_LIKE.test(cell.trim()) || DATE_LIKE.test(cell.trim());

/**
 * The 1-based header row: the record just before the first data row (one with a date), if it has as many columns as
 * most of the file and nothing that looks like data; otherwise the first such record. 1 when none fits.
 */
export function guessHeaderRow(records: string[][]): number {
    const modal = mode(records.map(r => r.length));
    const headerLike = (r: string[] | undefined) =>
        r !== undefined && r.length === modal && r.filter(c => c.trim() !== '').length >= 2 && !r.some(looksLikeData);
    const firstData = records.findIndex(r => r.length === modal && r.some(c => DATE_LIKE.test(c.trim())));
    if (firstData > 0 && headerLike(records[firstData - 1])) return firstData;
    const index = records.findIndex(headerLike);
    return index >= 0 ? index + 1 : 1;
}

/** "." or "," from sample amounts: the separator followed by one or two digits at the end; `fallback` otherwise. */
export function guessDecimalSeparator(values: string[], fallback: '.' | ','): '.' | ',' {
    let comma = 0;
    let point = 0;
    for (const raw of values) {
        const v = raw.trim().replace(/[)€-]+$/, '').trim();
        if (/\d,\d{1,2}$/.test(v)) comma++;
        else if (/\d\.\d{1,2}$/.test(v)) point++;
    }
    if (comma === point) return fallback;
    return comma > point ? ',' : '.';
}

interface DateCandidate {
    pattern: string;
    regex: RegExp;
}

/** Common bank date formats, as Java `DateTimeFormatter` patterns, with a regex naming day, month and year. */
const DATE_CANDIDATES: DateCandidate[] = [
    { pattern: 'dd/MM/yyyy', regex: /^(?<d>\d{2})\/(?<m>\d{2})\/(?<y>\d{4})$/ },
    { pattern: 'dd-MM-yyyy', regex: /^(?<d>\d{2})-(?<m>\d{2})-(?<y>\d{4})$/ },
    { pattern: 'dd.MM.yyyy', regex: /^(?<d>\d{2})\.(?<m>\d{2})\.(?<y>\d{4})$/ },
    { pattern: 'yyyy-MM-dd', regex: /^(?<y>\d{4})-(?<m>\d{2})-(?<d>\d{2})$/ },
    { pattern: 'yyyy-MM-dd HH:mm:ss', regex: /^(?<y>\d{4})-(?<m>\d{2})-(?<d>\d{2}) \d{2}:\d{2}:\d{2}$/ },
    { pattern: 'yyyy-MM-dd HH:mm', regex: /^(?<y>\d{4})-(?<m>\d{2})-(?<d>\d{2}) \d{2}:\d{2}$/ },
    { pattern: "yyyy-MM-dd'T'HH:mm:ss", regex: /^(?<y>\d{4})-(?<m>\d{2})-(?<d>\d{2})T\d{2}:\d{2}:\d{2}$/ },
    { pattern: 'dd/MM/yyyy HH:mm:ss', regex: /^(?<d>\d{2})\/(?<m>\d{2})\/(?<y>\d{4}) \d{2}:\d{2}:\d{2}$/ },
    { pattern: 'dd/MM/yyyy HH:mm', regex: /^(?<d>\d{2})\/(?<m>\d{2})\/(?<y>\d{4}) \d{2}:\d{2}$/ },
    { pattern: 'dd/MM/yy', regex: /^(?<d>\d{2})\/(?<m>\d{2})\/(?<y>\d{2})$/ },
    { pattern: 'MM/dd/yyyy', regex: /^(?<m>\d{2})\/(?<d>\d{2})\/(?<y>\d{4})$/ },
    { pattern: 'yyyy/MM/dd', regex: /^(?<y>\d{4})\/(?<m>\d{2})\/(?<d>\d{2})$/ },
];

/** The patterns offered in the date format field. */
export const DATE_FORMATS = DATE_CANDIDATES.map(c => c.pattern);

const validDay = (match: RegExpExecArray) => {
    const { d, m } = match.groups ?? {};
    return Number(m) >= 1 && Number(m) <= 12 && Number(d) >= 1 && Number(d) <= 31;
};

/** The first known format that reads every non-empty sample as a plausible date, or null. */
export function guessDateFormat(values: string[]): string | null {
    const samples = values.map(v => v.trim()).filter(v => v !== '');
    if (samples.length === 0) return null;
    const found = DATE_CANDIDATES.find(c =>
        samples.every(s => {
            const match = c.regex.exec(s);
            return match !== null && validDay(match);
        }),
    );
    return found?.pattern ?? null;
}

/** The column roles of a mapping (the settings that name a column). */
export type ColumnRole =
    | 'dateColumn'
    | 'amountColumn'
    | 'debitColumn'
    | 'creditColumn'
    | 'descriptionColumn'
    | 'counterpartyColumn'
    | 'currencyColumn'
    | 'feeColumn'
    | 'stateColumn'
    | 'balanceColumn'
    | 'externalIdColumn';

export const COLUMN_ROLES: readonly ColumnRole[] = [
    'dateColumn',
    'amountColumn',
    'debitColumn',
    'creditColumn',
    'descriptionColumn',
    'counterpartyColumn',
    'currencyColumn',
    'feeColumn',
    'stateColumn',
    'balanceColumn',
    'externalIdColumn',
];

/** Header words (lower-case, Italian and English) per role, most specific first. */
const ROLE_WORDS: [ColumnRole, RegExp][] = [
    ['dateColumn', /^(data( contabile| operazione| registrazione)?|date|started date|completed date|booking date|transaction date)$/],
    ['debitColumn', /^(dare|addebiti?|uscite|debit|debits|money out|importo dare)$/],
    ['creditColumn', /^(avere|accrediti?|entrate|credit|credits|money in|importo avere)$/],
    ['amountColumn', /^(importo|amount|importo (eur|euro)|ammontare|valore)$/],
    ['descriptionColumn', /^(descrizione( operazione)?|description|causale|dettagli|details|memo)$/],
    ['counterpartyColumn', /^(beneficiario|controparte|counterparty|merchant|esercente|payee|ordinante)$/],
    ['currencyColumn', /^(valuta|divisa|currency)$/],
    ['feeColumn', /^(commissioni?|fee|fees|spese)$/],
    ['stateColumn', /^(stato|state|status)$/],
    ['balanceColumn', /^(saldo|balance|saldo contabile)$/],
    ['externalIdColumn', /^(id|id operazione|riferimento|reference|transaction id|cro)$/],
];

/** Roles guessed from the header's names; each header is used once, the date falling back to any "data …" column. */
export function guessRoles(header: string[]): Partial<Record<ColumnRole, string>> {
    const roles: Partial<Record<ColumnRole, string>> = {};
    const used = new Set<string>();
    for (const [role, words] of ROLE_WORDS) {
        const name = header.find(h => !used.has(h) && words.test(h.trim().toLowerCase()));
        if (name !== undefined) {
            roles[role] = name;
            used.add(name);
        }
    }
    if (!roles.dateColumn) {
        const name = header.find(h => !used.has(h) && /^(data|date)\b/.test(h.trim().toLowerCase()));
        if (name !== undefined) roles.dateColumn = name;
    }
    if (roles.amountColumn && (roles.debitColumn || roles.creditColumn)) {
        delete roles.debitColumn;
        delete roles.creditColumn;
    }
    return roles;
}

/** The header cells, trimmed, as the server compares them (case-insensitively), without empty ones. */
export function headerNames(records: string[][], headerRow: number): string[] {
    const header = records[headerRow - 1] ?? [];
    const seen = new Set<string>();
    const names: string[] = [];
    for (const cell of header) {
        const name = cell.trim();
        if (name !== '' && !seen.has(name.toLowerCase())) {
            seen.add(name.toLowerCase());
            names.push(name);
        }
    }
    return names;
}

/** The values of a column (by header name) in the data records after the header. */
export function columnValues(records: string[][], headerRow: number, column: string): string[] {
    const header = records[headerRow - 1] ?? [];
    const index = header.findIndex(h => h.trim().toLowerCase() === column.trim().toLowerCase());
    if (index < 0) return [];
    return records.slice(headerRow).map(r => (r[index] ?? '').trim());
}

/** Distinct non-empty values of a column, upper-cased as the server compares states, most frequent first. */
export function distinctStates(records: string[][], headerRow: number, column: string, max = 20): string[] {
    const counts = new Map<string, number>();
    for (const v of columnValues(records, headerRow, column)) {
        if (v !== '') counts.set(v.toUpperCase(), (counts.get(v.toUpperCase()) ?? 0) + 1);
    }
    return [...counts.entries()]
        .sort((a, b) => b[1] - a[1])
        .slice(0, max)
        .map(([v]) => v);
}

/** Settings guessed from a file: everything a GENERIC mapping needs a starting point for. */
export function guessSettings(text: string): MappingSettings {
    const delimiter = guessDelimiter(text);
    const records = parseCsv(text, delimiter, 60);
    const headerRow = guessHeaderRow(records);
    const roles = guessRoles(headerNames(records, headerRow));
    const amountSamples = [roles.amountColumn, roles.debitColumn, roles.creditColumn]
        .filter((c): c is string => !!c)
        .flatMap(c => columnValues(records, headerRow, c));
    const dateSamples = roles.dateColumn ? columnValues(records, headerRow, roles.dateColumn) : [];
    return {
        delimiter,
        decimalSeparator: guessDecimalSeparator(amountSamples, delimiter === ';' ? ',' : '.'),
        dateFormat: guessDateFormat(dateSamples) ?? (delimiter === ';' ? 'dd/MM/yyyy' : 'yyyy-MM-dd'),
        headerRow,
        dateColumn: roles.dateColumn ?? '',
        amountColumn: roles.amountColumn ?? null,
        debitColumn: roles.debitColumn ?? null,
        creditColumn: roles.creditColumn ?? null,
        descriptionColumn: roles.descriptionColumn ?? null,
        counterpartyColumn: roles.counterpartyColumn ?? null,
        currencyColumn: roles.currencyColumn ?? null,
        feeColumn: roles.feeColumn ?? null,
        stateColumn: roles.stateColumn ?? null,
        skipStates: null,
        keepStates: null,
        externalIdColumn: roles.externalIdColumn ?? null,
        balanceColumn: roles.balanceColumn ?? null,
        invertSign: false,
    };
}

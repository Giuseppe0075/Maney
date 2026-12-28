/**
 * Reads the values of an Excel workbook (.xlsx) in the browser: a ZIP of XML files. Only what an import needs: the
 * sheets by name with the values Excel last computed, no formulas, styles or dates (Excel keeps dates as numbers).
 * The XML is written by programs in a fixed shape, so plain matching is enough and also works in the tests, without a DOM.
 */
export interface SheetRowCells {
    /** Row number, as Excel shows it. */
    row: number;
    /** Column letter to value; empty cells are absent. */
    cells: Record<string, string | number>;
}

export interface WorkbookSheet {
    name: string;
    rows: SheetRowCells[];
}

const ZIP_ENTRY = 0x04034b50;
const ZIP_DIRECTORY = 0x02014b50;
const ZIP_END = 0x06054b50;
const ZIP_END_SIZE = 22;
const DEFLATED = 8;

/** Whether the bytes start like a ZIP file, as every .xlsx does. */
export const isZip = (bytes: ArrayBuffer) => bytes.byteLength > ZIP_END_SIZE && new DataView(bytes).getUint32(0, true) === ZIP_ENTRY;

/** The text files of a ZIP, unpacked on request. Sizes come from the directory at the end: Google leaves them out of the entries. */
function unzip(bytes: ArrayBuffer) {
    const view = new DataView(bytes);
    let end = bytes.byteLength - ZIP_END_SIZE;
    while (end >= 0 && view.getUint32(end, true) !== ZIP_END) end--;
    if (end < 0) throw new Error('Not a ZIP file');
    const entries = new Map<string, { method: number; size: number; offset: number }>();
    let at = view.getUint32(end + 16, true);
    for (let i = view.getUint16(end + 10, true); i > 0 && view.getUint32(at, true) === ZIP_DIRECTORY; i--) {
        const nameLength = view.getUint16(at + 28, true);
        entries.set(new TextDecoder().decode(new Uint8Array(bytes, at + 46, nameLength)), {
            method: view.getUint16(at + 10, true),
            size: view.getUint32(at + 20, true),
            offset: view.getUint32(at + 42, true),
        });
        at += 46 + nameLength + view.getUint16(at + 30, true) + view.getUint16(at + 32, true);
    }
    return async (name: string): Promise<string | null> => {
        const entry = entries.get(name);
        if (!entry) return null;
        const start = entry.offset + 30 + view.getUint16(entry.offset + 26, true) + view.getUint16(entry.offset + 28, true);
        const packed = new Blob([new Uint8Array(bytes, start, entry.size)]);
        return entry.method === DEFLATED ? new Response(packed.stream().pipeThrough(new DecompressionStream('deflate-raw'))).text() : packed.text();
    };
}

const ENTITIES: Record<string, string> = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'" };
const unescape = (text: string) =>
    text.replace(/&(?:#x([\da-f]+)|#(\d+)|(\w+));/gi, (all, hex: string, decimal: string, name: string) => (name ? (ENTITIES[name] ?? all) : String.fromCodePoint(hex ? parseInt(hex, 16) : Number(decimal))));

const attribute = (tag: string, name: string) => {
    const found = new RegExp(`(?:^|\\s)${name}="([^"]*)"`).exec(tag);
    return found ? unescape(found[1]) : null;
};

/** The text of an `<si>` or `<is>`: its runs joined, without the phonetic hints of Japanese files. */
const richText = (xml: string) => [...xml.replace(/<rPh\b[\s\S]*?<\/rPh>/g, '').matchAll(/<t(?:\s[^>]*)?>([\s\S]*?)<\/t>/g)].map(m => unescape(m[1])).join('');

function readSheet(xml: string, shared: string[]): SheetRowCells[] {
    const rows = new Map<number, SheetRowCells>();
    for (const [, tag, body] of xml.matchAll(/<c\b([^>]*?)(?:\/>|>([\s\S]*?)<\/c>)/g)) {
        const place = /^([A-Z]+)(\d+)$/.exec(attribute(tag, 'r') ?? '');
        if (!body || !place) continue;
        const type = attribute(tag, 't');
        const raw = /<v(?:\s[^>]*)?>([\s\S]*?)<\/v>/.exec(body)?.[1];
        let value: string | number;
        if (type === 'inlineStr') value = richText(body);
        else if (raw == null) continue;
        else if (type === 's') value = shared[Number(raw)] ?? '';
        else if (type == null || type === 'n') value = Number(raw);
        else value = unescape(raw);
        if (value === '') continue;
        const row = Number(place[2]);
        if (!rows.has(row)) rows.set(row, { row, cells: {} });
        rows.get(row)!.cells[place[1]] = value;
    }
    return [...rows.values()];
}

/** Every sheet of the workbook, the hidden ones too. Throws when the file is not an Excel workbook. */
export async function readXlsx(bytes: ArrayBuffer): Promise<WorkbookSheet[]> {
    const read = unzip(bytes);
    const [workbook, relations, strings] = await Promise.all([read('xl/workbook.xml'), read('xl/_rels/workbook.xml.rels'), read('xl/sharedStrings.xml')]);
    if (!workbook || !relations) throw new Error('Not an Excel workbook');
    const shared = [...(strings ?? '').matchAll(/<si>([\s\S]*?)<\/si>/g)].map(m => richText(m[1]));
    const targets = new Map([...relations.matchAll(/<Relationship\b([^>]*)>/g)].map(m => [attribute(m[1], 'Id'), attribute(m[1], 'Target') ?? '']));
    const sheets = [...workbook.matchAll(/<sheet\b([^>]*)>/g)].map(m => ({ name: attribute(m[1], 'name') ?? '', target: targets.get(attribute(m[1], 'r:id')) ?? '' }));
    return Promise.all(
        sheets.map(async ({ name, target }) => {
            const path = target.startsWith('/') ? target.slice(1) : `xl/${target}`;
            return { name, rows: readSheet((await read(path)) ?? '', shared) };
        }),
    );
}

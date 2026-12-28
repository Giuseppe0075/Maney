import { describe, expect, it } from 'vitest';
import { decodeCsv, parseCsv } from './csvPreview';
import { movementsCsv } from './importTemplate';
import { isZip, readXlsx, type SheetRowCells, type WorkbookSheet } from './xlsx';
import { convertYearlyWorkbook, OPENING } from './yearlyWorkbook';

type Cell = string | number | null;

/** A sheet from its lines; the first one is row 1. */
const sheet = (name: string, ...lines: Cell[][]): WorkbookSheet => ({
    name,
    rows: lines
        .map((line, i): SheetRowCells => ({ row: i + 1, cells: Object.fromEntries(line.flatMap((v, c) => (v == null ? [] : [[String.fromCharCode(65 + c), v]]))) }))
        .filter(row => Object.keys(row.cells).length > 0),
});
const balances = (year: number, ...accounts: [string, number, number][]) =>
    sheet(String(year), [null, 'Cur', year - 1, 'gen', year], ['Cash'], ...accounts.map(([name, open, close]) => [name, 'EUR', open, null, close]), ['Total'], ['Patrimony', 'EUR', 1, null, 2]);
const EXPENSES = ['Type', 'Amount', 'Paid with', 'Month', 'Day', 'Specifiche'];
const FLOWS = ['From', 'Amount', 'To', 'Month', 'Day', 'Colonna 1'];

const workbook = [
    balances(2026, ['Banca', 130, 70.5], ['Carta', 0, 40], ['Contanti', 0, 5]),
    sheet('Spese 2026', [null, 'jan', 'feb'], ['Total', 99], EXPENSES, ['cibo fuori', 9.5, 'Banca', 6, 31, 'pizza'], ['Spesa', 0, 'Banca', 6, 1]),
    sheet('Entrate 2026', FLOWS, ['regalo ', 5, 'contanti', 1, 2], ['borsa', null, 'Banca', 12, 23]),
    sheet('Spostamenti 2026', FLOWS, ['Banca', 40, 'Carta', 2, 1, 'risparmi'], ['Banca', 10, 'zia', 3, 1, 'prestito'], ['Banca', 2, 'contanti', 3, 2]),
    balances(2025, ['Banca', 0, 130]),
    sheet('Spese 2025', EXPENSES, ['Spesa', 20.1, 'Banca', 11, 3]),
];

describe('convertYearlyWorkbook', () => {
    const converted = convertYearlyWorkbook(workbook)!;

    it('reads expenses, income and transfers of every year', () => {
        expect(converted.movements.slice(1)).toEqual([
            { date: '2025-11-03', cents: 2010, from: 'Banca', to: '', category: 'Spesa', subcategory: '', note: '', counted: true },
            { date: '2026-06-30', cents: 950, from: 'Banca', to: '', category: 'Cibo fuori', subcategory: '', note: 'pizza', counted: true },
            { date: '2026-01-02', cents: 500, from: '', to: 'Contanti', category: '', subcategory: '', note: 'regalo', counted: true },
            { date: '2026-02-01', cents: 4000, from: 'Banca', to: 'Carta', category: '', subcategory: '', note: 'risparmi', counted: true },
            { date: '2026-03-01', cents: 1000, from: 'Banca', to: '', category: '', subcategory: '', note: 'Zia · prestito', counted: false },
            { date: '2026-03-02', cents: 200, from: 'Banca', to: 'Contanti', category: '', subcategory: '', note: '', counted: true },
        ]);
        expect(converted.places[2]).toEqual({ sheet: 'Spese 2026', row: 4 });
    });

    it('opens the first year with what its movements leave unexplained', () => {
        expect(converted.openings).toEqual([{ account: 'Banca', cents: 15010 }]);
        expect(converted.movements[0]).toMatchObject({ date: '2025-11-02', cents: 15010, from: OPENING, to: 'Banca' });
        const overdrawn = convertYearlyWorkbook([balances(2025, ['Banca', 0, -50]), workbook[5]])!;
        expect(overdrawn.movements[0]).toMatchObject({ cents: 2990, from: 'Banca', to: OPENING });
    });

    it('says which rows it left out or changed, and which balances differ', () => {
        expect(converted.issues).toEqual([
            { error: false, kind: 'day', at: { sheet: 'Spese 2026', row: 4 }, date: '2026-06-30' },
            { error: false, kind: 'zero', at: { sheet: 'Spese 2026', row: 5 } },
            { error: false, kind: 'noAmount', at: { sheet: 'Entrate 2026', row: 3 } },
            { error: false, kind: 'outside', name: 'Zia', count: 1 },
            { error: false, kind: 'balance', account: 'Banca', year: 2026, sheetCents: 7050, cents: 6850 },
            { error: false, kind: 'balance', account: 'Contanti', year: 2026, sheetCents: 500, cents: 700 },
        ]);
    });

    it('stops at what it cannot read', () => {
        const rows = [['Spesa', 'dieci', 'Banca', 1, 1], ['Spesa', -3, 'Banca', 1, 1], ['Spesa', 1, 'Banca', 13, 1], ['Spesa', 1, null, 1, 1], [null, 1, 'Banca', 1, 1]] as Cell[][];
        const { issues, movements } = convertYearlyWorkbook([sheet('Spese 2026', EXPENSES, ...rows), sheet('Spostamenti 2026', FLOWS, ['Banca', 1, 'banca', 1, 1])])!;
        expect(issues.map(i => i.error && i.kind)).toEqual(['amount', 'amount', 'date', 'account', 'category', 'account']);
        expect(movements).toHaveLength(0);
        expect(convertYearlyWorkbook([sheet('Foglio1', EXPENSES)])).toBeNull();
    });

    it('takes a category column on the income and a subcategory one', () => {
        const { movements } = convertYearlyWorkbook([sheet('Entrate 2026', ['Da', 'Importo', 'A', 'Mese', 'Giorno', 'Categoria', 'Sottocategoria', 'Note'], ['azienda', 100, 'Banca', 1, 27, 'stipendio', 'tredicesima', 'extra'])])!;
        expect(movements[0]).toMatchObject({ to: 'Banca', category: 'Stipendio', subcategory: 'Tredicesima', note: 'azienda · extra' });
    });

    it.each([
        ['it', ';', ['02/11/2025', '150,10', 'Saldo iniziale', 'Banca', '', '', '', '', '']],
        ['en', ',', ['2025-11-02', '150.10', 'Opening balance', 'Banca', '', '', '', '', '']],
    ])('writes the general CSV in %s', (language, separator, opening) => {
        const records = parseCsv(decodeCsv(new TextEncoder().encode(movementsCsv(converted.movements, language))), separator);
        expect(records[1]).toEqual(opening);
        expect(records).toHaveLength(8);
        expect(records[6].at(-1)).toBe('no');
    });
});

/** A ZIP as Google Sheets writes it: deflated, with the sizes only in the directory at the end. */
async function zip(files: Record<string, string>): Promise<ArrayBuffer> {
    const parts: Uint8Array[] = [];
    const directory: Uint8Array[] = [];
    let offset = 0;
    for (const [name, content] of Object.entries(files)) {
        const packed = new Uint8Array(await new Response(new Blob([content]).stream().pipeThrough(new CompressionStream('deflate-raw'))).arrayBuffer());
        const label = new TextEncoder().encode(name);
        const local = new DataView(new ArrayBuffer(30));
        local.setUint32(0, 0x04034b50, true);
        local.setUint16(26, label.length, true);
        const entry = new DataView(new ArrayBuffer(46));
        entry.setUint32(0, 0x02014b50, true);
        entry.setUint16(10, 8, true);
        entry.setUint32(20, packed.length, true);
        entry.setUint16(28, label.length, true);
        entry.setUint32(42, offset, true);
        parts.push(new Uint8Array(local.buffer), label, packed);
        directory.push(new Uint8Array(entry.buffer), label);
        offset += 30 + label.length + packed.length;
    }
    const end = new DataView(new ArrayBuffer(22));
    end.setUint32(0, 0x06054b50, true);
    end.setUint16(10, Object.keys(files).length, true);
    end.setUint32(16, offset, true);
    return new Blob([...parts, ...directory, new Uint8Array(end.buffer)] as BlobPart[]).arrayBuffer();
}

describe('readXlsx', () => {
    it('reads the values of every sheet', async () => {
        const bytes = await zip({
            'xl/workbook.xml': '<workbook><sheets><sheet state="hidden" name="Spese &amp; co" sheetId="1" r:id="rId3"/></sheets></workbook>',
            'xl/_rels/workbook.xml.rels': '<Relationships><Relationship Id="rId3" Type="t" Target="worksheets/sheet1.xml"/></Relationships>',
            'xl/sharedStrings.xml': '<sst><si><t>Tipo</t></si><si><r><t xml:space="preserve">caffè </t></r><r><t>&#8364; &lt;3</t></r></si></sst>',
            'xl/worksheets/sheet1.xml':
                '<worksheet><cols><col min="1"/></cols><sheetData><row r="2"><c r="A2" s="4" t="s"><v>0</v></c><c r="B2" s="1"/><c r="AB2"><f>1+1.5</f><v>2.5</v></c></row><row r="3"><c r="A3" t="s"><v>1</v></c><c r="B3" t="inlineStr"><is><t>a</t></is></c><c r="C3" t="str"><f>IF(1,"")</f><v></v></c></row></sheetData></worksheet>',
        });
        expect(isZip(bytes)).toBe(true);
        expect(await readXlsx(bytes)).toEqual([
            {
                name: 'Spese & co',
                rows: [
                    { row: 2, cells: { A: 'Tipo', AB: 2.5 } },
                    { row: 3, cells: { A: 'caffè € <3', B: 'a' } },
                ],
            },
        ]);
    });

    it('refuses other files', async () => {
        expect(isZip(new TextEncoder().encode('Data;Importo;Da;A;Categoria').buffer)).toBe(false);
        await expect(readXlsx(await zip({ 'altro.txt': 'ciao' }))).rejects.toThrow();
    });
});

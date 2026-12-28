import { OPENING, type ConvertedWorkbook } from './yearlyWorkbook';

/**
 * Example files for the import of historical movements (docs/historical-csv-import.md): an opening balance, an expense,
 * an income, a transfer and money lent that is not counted as spending. The Italian one uses semicolons and decimal commas, as
 * spreadsheets set to Italian write them; the byte order mark makes Excel read accents correctly.
 * SheetImportIntegrationTest imports the same content.
 */
const BOM = '\uFEFF';

const ITALIAN = [
    'Data;Importo;Da;A;Categoria;Sottocategoria;Note;Tag;Conteggia',
    '01/01/2026;1.000,00;Saldo iniziale;Banca;;;;;',
    '14/01/2026;12,50;Banca;;Spesa;Supermercato;Mercato;;',
    '28/01/2026;1.500,00;;Banca;Stipendio;;Gennaio;;',
    '30/01/2026;300,00;Banca;Risparmi;;;Da parte;;',
    '07/02/2026;120,00;Banca;;Altro;;Prestito a un amico;;no',
];

const ENGLISH = [
    'Date,Amount,From,To,Category,Subcategory,Notes,Tags,Counted',
    '2026-01-01,1000.00,Opening balance,Bank,,,,,',
    '2026-01-14,12.50,Bank,,Groceries,Supermarket,Market,,',
    '2026-01-28,1500.00,,Bank,Salary,,January,,',
    '2026-01-30,300.00,Bank,Savings,,,Set aside,,',
    '2026-02-07,120.00,Bank,,Other,,Loan to a friend,,no',
];

export function importTemplate(language: string): { fileName: string; csv: string } {
    const italian = language.startsWith('it');
    return {
        fileName: italian ? 'maney-movimenti.csv' : 'maney-transactions.csv',
        csv: `${BOM}${(italian ? ITALIAN : ENGLISH).join('\n')}\n`,
    };
}

const quoted = (cell: string) => (/[",;\n\r]/.test(cell) ? `"${cell.replaceAll('"', '""')}"` : cell);

/** Movements read from a workbook as a file of this import, in the user's language like the examples. */
export function movementsCsv(movements: ConvertedWorkbook['movements'], language: string): string {
    const italian = language.startsWith('it');
    const opening = italian ? 'Saldo iniziale' : 'Opening balance';
    const separator = italian ? ';' : ',';
    const lines = movements.map(m => {
        const amount = (m.cents / 100).toFixed(2);
        const cells = [
            italian ? m.date.split('-').reverse().join('/') : m.date,
            italian ? amount.replace('.', ',') : amount,
            m.from === OPENING ? opening : m.from,
            m.to === OPENING ? opening : m.to,
            m.category,
            m.subcategory,
            m.note,
            '',
            m.counted ? '' : 'no',
        ];
        return cells.map(quoted).join(separator);
    });
    return `${BOM}${[(italian ? ITALIAN : ENGLISH)[0], ...lines].join('\n')}\n`;
}

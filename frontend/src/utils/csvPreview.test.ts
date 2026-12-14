import { describe, expect, it } from 'vitest';
import {
    columnValues,
    decodeCsv,
    distinctStates,
    guessDateFormat,
    guessDecimalSeparator,
    guessDelimiter,
    guessHeaderRow,
    guessRoles,
    guessSettings,
    headerNames,
    parseCsv,
} from './csvPreview';

describe('parseCsv', () => {
    it('splits on the delimiter and line breaks of any kind', () => {
        expect(parseCsv('a,b,c\r\n1,2,3\n4,5,6\r7,8,9', ',')).toEqual([
            ['a', 'b', 'c'],
            ['1', '2', '3'],
            ['4', '5', '6'],
            ['7', '8', '9'],
        ]);
    });

    it('keeps delimiters, line breaks and doubled quotes inside quoted fields', () => {
        const text = 'Data;Descrizione;Importo\n01/12/2026;"Bar; Caffè ""Roma""";"-1,50"\n02/12/2026;"due\nrighe";3\n';
        expect(parseCsv(text, ';')).toEqual([
            ['Data', 'Descrizione', 'Importo'],
            ['01/12/2026', 'Bar; Caffè "Roma"', '-1,50'],
            ['02/12/2026', 'due\nrighe', '3'],
        ]);
    });

    it('ignores blank lines, so the header row counts records', () => {
        expect(parseCsv('\n\nTitle\n\na,b\n\n1,2\n', ',')).toEqual([['Title'], ['a', 'b'], ['1', '2']]);
    });

    it('keeps empty fields, a line of delimiters and an empty quoted field', () => {
        expect(parseCsv('a,,c\n,,\n""', ',')).toEqual([['a', '', 'c'], ['', '', ''], ['']]);
    });

    it('drops a byte order mark and stops after maxRecords', () => {
        expect(parseCsv('﻿a,b\n1,2\n3,4', ',', 2)).toEqual([
            ['a', 'b'],
            ['1', '2'],
        ]);
    });

    it('reads a tab-separated file', () => {
        expect(parseCsv('a\tb\n1\t2', '\t')).toEqual([
            ['a', 'b'],
            ['1', '2'],
        ]);
    });
});

describe('decodeCsv', () => {
    it('reads UTF-8 and drops the BOM', () => {
        const bytes = new TextEncoder().encode('﻿Caffè,1');
        expect(decodeCsv(bytes)).toBe('Caffè,1');
    });

    it('falls back to Windows-1252 when the bytes are not UTF-8', () => {
        // "Caffè €" in Windows-1252: è = 0xE8, € = 0x80.
        const bytes = new Uint8Array([0x43, 0x61, 0x66, 0x66, 0xe8, 0x20, 0x80]);
        expect(decodeCsv(bytes)).toBe('Caffè €');
    });
});

describe('guessDelimiter', () => {
    it('picks the delimiter that splits lines consistently', () => {
        expect(guessDelimiter('a,b,c\n1,2,3')).toBe(',');
        expect(guessDelimiter('Data;Importo;Descrizione\n01/12/2026;-1,50;Bar, centro')).toBe(';');
        expect(guessDelimiter('a\tb\n1\t2')).toBe('\t');
    });

    it('is not fooled by commas inside quotes or decimal commas', () => {
        expect(guessDelimiter('Data;Importo;Note\n01/12/2026;"1,50";"a, b, c, d"\n02/12/2026;2,00;x')).toBe(';');
    });

    it('defaults to a comma for a single column', () => {
        expect(guessDelimiter('only\none')).toBe(',');
    });
});

describe('guessHeaderRow', () => {
    it('skips a preamble before the header', () => {
        const records = parseCsv(
            'Estratto conto;;\nIntestatario;Mario;\nData;Descrizione;Importo\n01/12/2026;Bar;-1,50\n02/12/2026;Pane;-2,00',
            ';',
        );
        expect(guessHeaderRow(records)).toBe(3);
    });

    it('is 1 for a plain file', () => {
        expect(guessHeaderRow(parseCsv('a,b\n1,2', ','))).toBe(1);
    });
});

describe('guessDecimalSeparator', () => {
    it('reads the separator before one or two final digits', () => {
        expect(guessDecimalSeparator(['-1,50', '1.234,56', '3'], '.')).toBe(',');
        expect(guessDecimalSeparator(['-1.50', '1,234.56'], ',')).toBe('.');
    });

    it('falls back when the samples say nothing', () => {
        expect(guessDecimalSeparator(['3', '1.000'], ',')).toBe(',');
    });
});

describe('guessDateFormat', () => {
    it.each([
        [['01/12/2026', '31/12/2026'], 'dd/MM/yyyy'],
        [['2026-12-08 10:28:16'], 'yyyy-MM-dd HH:mm:ss'],
        [['2026-12-08'], 'yyyy-MM-dd'],
        [['08.12.2026'], 'dd.MM.yyyy'],
        [['12/31/2026'], 'MM/dd/yyyy'],
    ])('%j → %s', (values, expected) => {
        expect(guessDateFormat(values)).toBe(expected);
    });

    it('is null for values that are not dates', () => {
        expect(guessDateFormat(['ieri'])).toBeNull();
        expect(guessDateFormat([])).toBeNull();
    });
});

describe('guessRoles', () => {
    it('maps an Italian header, keeping "Data valuta" out of the currency', () => {
        expect(guessRoles(['Data', 'Data valuta', 'Descrizione', 'Dare', 'Avere', 'Saldo'])).toEqual({
            dateColumn: 'Data',
            descriptionColumn: 'Descrizione',
            debitColumn: 'Dare',
            creditColumn: 'Avere',
            balanceColumn: 'Saldo',
        });
    });

    it('maps the Revolut header', () => {
        const roles = guessRoles([
            'Type',
            'Product',
            'Started Date',
            'Completed Date',
            'Description',
            'Amount',
            'Fee',
            'Currency',
            'State',
            'Balance',
        ]);
        expect(roles).toMatchObject({
            dateColumn: 'Completed Date',
            amountColumn: 'Amount',
            descriptionColumn: 'Description',
            feeColumn: 'Fee',
            currencyColumn: 'Currency',
            stateColumn: 'State',
            balanceColumn: 'Balance',
        });
    });

    it('falls back to any "data …" column for the date', () => {
        expect(guessRoles(['Data operazione contabile', 'Importo']).dateColumn).toBe('Data operazione contabile');
    });
});

describe('columns', () => {
    const records = parseCsv('Data;Stato;Importo\n01/12/2026;ok;1\n02/12/2026;REVERTED;2\n03/12/2026;OK;3', ';');

    it('lists header names trimmed and without empty or repeated ones', () => {
        expect(headerNames(parseCsv(' a ;;A;b', ';'), 1)).toEqual(['a', 'b']);
    });

    it('reads a column by name, case-insensitively', () => {
        expect(columnValues(records, 1, 'importo')).toEqual(['1', '2', '3']);
        expect(columnValues(records, 1, 'missing')).toEqual([]);
    });

    it('lists distinct states upper-cased, most frequent first', () => {
        expect(distinctStates(records, 1, 'Stato')).toEqual(['OK', 'REVERTED']);
    });
});

describe('guessSettings', () => {
    it('guesses a whole Italian mapping', () => {
        const text = 'Data;Descrizione;Importo;Saldo\n01/12/2026;Bar;-1,50;100,00\n02/12/2026;Stipendio;1.500,00;1.600,00';
        expect(guessSettings(text)).toMatchObject({
            delimiter: ';',
            decimalSeparator: ',',
            dateFormat: 'dd/MM/yyyy',
            headerRow: 1,
            dateColumn: 'Data',
            amountColumn: 'Importo',
            descriptionColumn: 'Descrizione',
            balanceColumn: 'Saldo',
        });
    });
});

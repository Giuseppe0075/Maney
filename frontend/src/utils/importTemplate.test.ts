import { describe, expect, it } from 'vitest';
import { decodeCsv, parseCsv } from './csvPreview';
import { importTemplate } from './importTemplate';

describe('importTemplate', () => {
    it.each([
        ['it-IT', ';', 'Data', 'maney-movimenti.csv'],
        ['en', ',', 'Date', 'maney-transactions.csv'],
    ])('gives a complete file in %s', (language, delimiter, firstHeader, fileName) => {
        const template = importTemplate(language);
        const records = parseCsv(decodeCsv(new TextEncoder().encode(template.csv)), delimiter);

        expect(template.fileName).toBe(fileName);
        expect(records[0][0]).toBe(firstHeader);
        expect(records).toHaveLength(5);
        expect(records.every(record => record.length === 9)).toBe(true);
    });
});

import { describe, expect, it } from 'vitest';
import { parseQuickEntry } from './quickEntry';

const read = (text: string) => parseQuickEntry(text, 'it-IT', '2026-12-22');

describe('parseQuickEntry', () => {
    it('reads amount, note and day in any order', () => {
        expect(read('12,50 pizza ieri')).toEqual({ kind: 'EXPENSE', amount: 12.5, note: 'pizza', date: '2026-12-21' });
        expect(read('pizza con Luca 1.012,50€')).toEqual({ kind: 'EXPENSE', amount: 1012.5, note: 'pizza con Luca', date: '2026-12-22' });
        expect(read("altroieri 5 € bus")).toEqual({ kind: 'EXPENSE', amount: 5, note: 'bus', date: '2026-12-20' });
    });
    it('makes an income of a plus sign', () => {
        expect(read('+80 rimborso 3/12')).toEqual({ kind: 'INCOME', amount: 80, note: 'rimborso', date: '2026-12-03' });
    });
    it('takes a day still to come this year as last year’s, and an impossible one as words', () => {
        expect(read('10 regalo 24/12')?.date).toBe('2025-12-24');
        expect(read('10 regalo 31/2')).toMatchObject({ note: 'regalo 31/2', date: '2026-12-22' });
        expect(read('10 regalo 3/1/2024')?.date).toBe('2024-01-03');
    });
    it('keeps a second number in the note', () => {
        expect(read('10 cinema 2 biglietti')).toMatchObject({ amount: 10, note: 'cinema 2 biglietti' });
    });
    it('is nothing without an amount', () => {
        expect(read('pizza ieri')).toBeNull();
        expect(read('0 pizza')).toBeNull();
        expect(read('')).toBeNull();
    });
});

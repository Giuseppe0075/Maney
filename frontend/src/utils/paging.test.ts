import { describe, expect, it } from 'vitest';
import { pageOfItem } from './paging';

describe('pageOfItem', () => {
    it('the first item of the list is on page 0', () => {
        expect(pageOfItem(0, [7], 7, 20)).toBe(0);
    });

    it('counts the newer days, then its place among the same day (id descending)', () => {
        // 19 newer trades, then the day 12, 9, 4: 9 is the 21st item, so page 1.
        expect(pageOfItem(19, [12, 9, 4], 9, 20)).toBe(1);
        // 12 is the 20th item, still page 0.
        expect(pageOfItem(19, [12, 9, 4], 12, 20)).toBe(0);
    });

    it('same-day trades with a lower id do not push it down', () => {
        // Counting every trade dated on or after the day would give 23 items and page 1.
        expect(pageOfItem(18, [30, 25, 9, 4, 2], 25, 20)).toBe(0);
    });

    it('page boundaries', () => {
        expect(pageOfItem(39, [5], 5, 20)).toBe(1);
        expect(pageOfItem(40, [5], 5, 20)).toBe(2);
    });

    it('an item missing from the same-day slice goes after it', () => {
        expect(pageOfItem(0, Array.from({ length: 200 }, (_, i) => 1000 - i), 3, 20)).toBe(10);
    });
});

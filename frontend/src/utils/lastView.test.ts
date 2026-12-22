import { describe, expect, it } from 'vitest';
import { addressToKeep, addressToOpen, flowsPath, restoredPeriod, storedPeriod } from './lastView';

describe('the remembered period', () => {
    it('follows the calendar when it was the current one', () => {
        expect(restoredPeriod(storedPeriod('2026-12', '2026-12'), '2027-01')).toBe('2027-01');
        expect(restoredPeriod(storedPeriod('2026', '2026-12'), '2027-01')).toBe('2027');
    });
    it('stays on a past one', () => {
        expect(restoredPeriod(storedPeriod('2025-08', '2026-12'), '2027-01')).toBe('2025-08');
        expect(restoredPeriod(storedPeriod('2024', '2026-12'), '2027-01')).toBe('2024');
    });
    it('falls back to this year', () => {
        for (const stored of [null, '', 'nonsense', '2026-13', '2031']) expect(restoredPeriod(stored, '2026-12')).toBe('2026');
    });
});

describe('the remembered address', () => {
    it('keeps the filters of the movements but not a search, a day or the period', () => {
        expect(addressToKeep('/money', '?p=2026-08&category=4&q=pizza&day=2026-08-03')).toBe('/money?category=4');
        expect(addressToKeep('/money', '?p=2026-08')).toBe('/money');
    });
    it('is the page alone elsewhere, and never the preferences', () => {
        expect(addressToKeep('/money/import', '?shared=1')).toBe('/money/import');
        expect(addressToKeep('/money/import/8', '')).toBe('/money/import');
        expect(addressToKeep('/liquidity/nothing', '')).toBeNull();
        expect(addressToKeep('/investments/allocation', '')).toBeNull();
        expect(addressToKeep('/investments/10', '')).toBe('/investments/10');
        expect(addressToKeep('/settings/history', '')).toBeNull();
    });
    it('opens with the period put back', () => {
        expect(addressToOpen('/money?category=4', 'month', '2027-01')).toBe('/money?p=2027-01&category=4');
        expect(addressToOpen('/money', 'year', '2027-01')).toBe('/money');
        expect(addressToOpen('/investments', '2024', '2027-01')).toBe('/investments');
        expect(addressToOpen('/money/budgets', '2024', '2027-01')).toBe('/money/budgets');
    });
    it('goes nowhere without a page of this app', () => {
        for (const kept of [null, '', '/', '//evil.example', 'https://evil.example']) expect(addressToOpen(kept, null, '2027-01')).toBeNull();
    });
});

describe('flowsPath', () => {
    it('leaves out the current year only', () => {
        expect(flowsPath('2026', '2026-12')).toBe('/money');
        expect(flowsPath('2025', '2026-12')).toBe('/money?p=2025');
        expect(flowsPath('2026-12', '2026-12')).toBe('/money?p=2026-12');
    });
});

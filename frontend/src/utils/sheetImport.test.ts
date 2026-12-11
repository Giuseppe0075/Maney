import { describe, expect, it } from 'vitest';
import { defaultSkippedCategories } from './sheetImport';

describe('defaultSkippedCategories', () => {
    it('picks the PAC categories and subcategories only', () => {
        expect(
            defaultSkippedCategories([
                '📈 Investimenti PAC',
                '📈 Investimenti',
                '📈 Investimenti › PAC',
                '🛒 Spesa',
                '🏠 Spaccio',
                'Pacchi',
            ]),
        ).toEqual(['📈 Investimenti PAC', '📈 Investimenti › PAC']);
    });
});

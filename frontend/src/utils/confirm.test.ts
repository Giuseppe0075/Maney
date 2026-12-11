import { describe, expect, it } from 'vitest';
import { confirmsDeletion } from './confirm';

describe('confirmsDeletion', () => {
    it('needs the whole word, in any case', () => {
        expect(confirmsDeletion('CANCELLA', 'CANCELLA')).toBe(true);
        expect(confirmsDeletion('  cancella ', 'CANCELLA')).toBe(true);
        expect(confirmsDeletion('CANCEL', 'CANCELLA')).toBe(false);
        expect(confirmsDeletion('', 'CANCELLA')).toBe(false);
    });
});

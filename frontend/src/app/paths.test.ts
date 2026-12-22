import { describe, expect, it } from 'vitest';
import { PATHS, PLACES, placeOf, roomOf, type Place, type Room } from './paths';

describe('roomOf and placeOf', () => {
    it('find every page in its own room', () => {
        for (const [room, places] of Object.entries(PLACES) as [Room, Place[]][]) {
            for (const place of places) {
                expect(roomOf(PATHS[place])).toBe(room);
                expect(placeOf(PATHS[place])).toBe(place);
            }
        }
    });
    it('keep a detail page in the place it belongs to', () => {
        expect(placeOf('/money/import/8')).toBe('import');
        expect(roomOf('/investments/10')).toBe('invest');
        expect(placeOf('/investments/10')).toBe('invest');
    });
    it('do not take a longer name for the same address', () => {
        expect(roomOf('/moneybox')).toBe('worth');
    });
});

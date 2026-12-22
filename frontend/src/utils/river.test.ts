import { describe, expect, it } from 'vitest';
import { bandPath, foldSmall, layoutRiver } from './river';

const height = (band: { top: number; bottom: number }) => band.bottom - band.top;

describe('layoutRiver', () => {
    const river = layoutRiver([{ key: 'in', amount: 1000 }], [{ key: 'a', amount: 700 }, { key: 'b', amount: 290 }, { key: 'c', amount: 10 }], 300, 20, 4);

    it('draws every band at the same scale and fills the trunk', () => {
        const scale = height(river.trunk) / 1000;
        [...river.sources, ...river.destinations].forEach(band => expect(height(band.end)).toBeCloseTo(height(band.trunk)));
        expect(river.destinations.map(band => height(band.end) / scale).map(Math.round)).toEqual([700, 290, 10]);
        expect(river.destinations.reduce((sum, band) => sum + height(band.trunk), 0)).toBeCloseTo(height(river.trunk));
    });
    it('gives a thin band room for its label, within the height', () => {
        expect(river.destinations[2].label.height).toBe(20);
        const last = river.destinations[2].label;
        expect(river.destinations[0].label.top).toBeGreaterThanOrEqual(-0.01);
        expect(last.top + last.height).toBeLessThanOrEqual(300.01);
    });
    it('writes a source on its band, or under it when the band is too thin', () => {
        const [wide, thin] = layoutRiver([{ key: 'pay', amount: 990 }, { key: 'dividend', amount: 10 }], [{ key: 'a', amount: 1000 }], 300, 20, 4, 40).sources;
        expect(wide.label).toMatchObject({ onBand: true, top: wide.end.top });
        expect(thin.label.onBand).toBe(false);
        expect(thin.label.top).toBeCloseTo(thin.end.bottom);
        expect(thin.end.top).toBeGreaterThan(wide.end.bottom);
        expect(thin.label.top + thin.label.height).toBeLessThanOrEqual(300.01);
    });
    it('survives an empty side', () => {
        expect(layoutRiver([], [], 300, 20, 4).destinations).toEqual([]);
    });
});

describe('foldSmall', () => {
    it('adds the smallest up, unless that would only rename one', () => {
        const nodes = [5, 1, 3, 2].map((amount, i) => ({ key: String(i), amount }));
        expect(foldSmall(nodes, 2, 'rest')).toEqual([{ key: '0', amount: 5 }, { key: '2', amount: 3 }, { key: 'rest', amount: 3 }]);
        expect(foldSmall(nodes, 3, 'rest')).toHaveLength(4);
    });
});

it('bandPath closes the shape it opens', () => {
    expect(bandPath(0, { top: 0, bottom: 10 }, 100, { top: 20, bottom: 30 })).toBe('M0.0 0.0C50.0 0.0 50.0 20.0 100.0 20.0V30.0C50.0 30.0 50.0 10.0 0.0 10.0Z');
    expect(bandPath(0, { top: 0, bottom: 10 }, 100, { top: 20, bottom: 30 }, 40)).toBe('M0.0 0.0H40.0C70.0 0.0 70.0 20.0 100.0 20.0V30.0C70.0 30.0 70.0 10.0 40.0 10.0H0.0Z');
});

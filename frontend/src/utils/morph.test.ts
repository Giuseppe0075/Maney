import { describe, expect, it } from 'vitest';
import { mix, resample, settle } from './morph';

describe('resample', () => {
    it('joins the points with straight lines', () => {
        expect(resample([0, 0.5, 1], [0, 10, 0], false, 5)).toEqual([0, 5, 10, 5, 0]);
    });
    it('holds each value until the next one with steps', () => {
        expect(resample([0, 0.5, 1], [1, 2, 3], true, 5)).toEqual([1, 1, 2, 2, 3]);
    });
    it('stays level outside the points, as after the last quote of a session', () => {
        expect(resample([0.25, 0.5], [3, 7], false, 5)).toEqual([3, 3, 7, 7, 7]);
    });
    it('makes nothing of nothing and a level line of one point', () => {
        expect(resample([], [], false, 3)).toEqual([]);
        expect(resample([0], [4], false, 3)).toEqual([4, 4, 4]);
    });
});

describe('the move from one line to another', () => {
    it('starts at the old one and ends exactly at the new one', () => {
        expect(mix([0, 10], [10, 20], settle(0))).toEqual([0, 10]);
        expect(mix([0, 10], [10, 20], settle(1))).toEqual([10, 20]);
    });
});

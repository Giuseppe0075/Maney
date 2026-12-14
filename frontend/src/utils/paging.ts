/**
 * The page (0-based) that holds an item in a list sorted newest first by date, then by id descending, as
 * `GET /trades` returns it.
 *
 * @param newer how many items are dated strictly after the item's date
 * @param sameDayIds the ids dated the same day, in list order (id descending)
 * @param id the item's id
 */
export function pageOfItem(newer: number, sameDayIds: readonly number[], id: number, pageSize: number): number {
    const found = sameDayIds.indexOf(id);
    // Not in the slice we got (more than one page of the same day): it can only come after it.
    const index = newer + (found >= 0 ? found : sameDayIds.length);
    return Math.floor(index / pageSize);
}

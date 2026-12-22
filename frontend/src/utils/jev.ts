/**
 * Pure logic of Jev's category suggestions on the bank import review (docs/jev-suggestions.md): which rows Jev is
 * asked about, sure and unsure suggestions, merging its answer into the page, and walking the pending rows in the
 * quick review.
 */
import type { BankImport, BankImportRow, SuggestionAlternative } from '../types/bankImport';

/** Alternatives the quick review offers with the keys 1..N. */
export const MAX_ALTERNATIVE_KEYS = 3;

/** Whether `/suggest` asks Jev about a row: pending, an expense or income, not matched by a rule, not decided by the user. */
export const jevEligible = (row: BankImportRow) =>
    row.status === 'PENDING' &&
    (row.kind === 'EXPENSE' || row.kind === 'INCOME') &&
    row.suggestionSource !== 'RULE' &&
    !row.userDecided;

/** Whether a row's category is Jev's and Jev is sure about it (the server decides: `suggestionUnsure`). */
export const isSure = (row: Pick<BankImportRow, 'suggestionSource' | 'suggestionUnsure'>) =>
    row.suggestionSource === 'JEV' && !row.suggestionUnsure;

/** A row Jev isn't sure about that still waits for the user's decision. */
export const isUnsure = (row: Pick<BankImportRow, 'suggestionUnsure' | 'status' | 'userDecided'>) =>
    row.suggestionUnsure && row.status === 'PENDING' && !row.userDecided;

/**
 * Lays Jev's answer (`fresh`) over the import the page holds (`latest`): a row that is pending, with the same kind, on
 * both sides takes the fresh category and suggestion. Every other row, and the import itself, stay as in `latest`
 * (which may already be newer than `fresh`); so do rows the user decided (`userDecided` on either side, or in
 * `touched`: edited in this visit) and rows a rule matched since (a "remember" saved while Jev was answering).
 */
export function mergeSuggestions(latest: BankImport, fresh: BankImport, touched: ReadonlySet<number>): BankImport {
    const answers = new Map(fresh.rows.map(row => [row.id, row]));
    let changed = false;
    const rows = latest.rows.map(row => {
        const answer = answers.get(row.id);
        if (!answer || touched.has(row.id) || row.userDecided || answer.userDecided) return row;
        if (row.status !== 'PENDING' || answer.status !== 'PENDING' || row.kind !== answer.kind) return row;
        if (row.suggestionSource === 'RULE' && answer.suggestionSource !== 'RULE') return row;
        changed = true;
        return {
            ...row,
            categoryId: answer.categoryId,
            suggestionSource: answer.suggestionSource,
            suggestedRuleId: answer.suggestedRuleId,
            suggestionProbability: answer.suggestionProbability,
            suggestionFit: answer.suggestionFit,
            suggestionAlternatives: answer.suggestionAlternatives,
            suggestionUnsure: answer.suggestionUnsure,
        };
    });
    const assistantAvailable = fresh.assistantAvailable;
    if (!changed && assistantAvailable === latest.assistantAvailable) return latest;
    return { ...latest, assistantAvailable, rows };
}

/**
 * The index in `order` of the next row still to review after `from`, wrapping around to the start; null when none is
 * left. `isPending` says whether a row still needs a decision.
 */
export function nextPendingIndex(order: number[], from: number, isPending: (id: number) => boolean): number | null {
    for (let step = 1; step <= order.length; step++) {
        const index = (from + step) % order.length;
        if (index !== from && isPending(order[index])) return index;
    }
    return null;
}

/**
 * Jev's other categories for a row in the quick review (keys 1..N): none for a transfer, and only categories that still
 * exist (`known`).
 */
export const quickAlternatives = (
    row: Pick<BankImportRow, 'kind' | 'suggestionAlternatives'>,
    known: (categoryId: number) => boolean,
): SuggestionAlternative[] =>
    row.kind === 'TRANSFER' ? [] : row.suggestionAlternatives.filter(a => known(a.categoryId)).slice(0, MAX_ALTERNATIVE_KEYS);

const comparable = (text: string) => text.trim().replace(/\s+/g, ' ').toLowerCase();

/**
 * The detail the quick review shows under a row's description: the kind of merchant the statement gives, else the
 * counterparty when it adds something (not shown as the title already, not the description itself or part of it).
 */
export function rowDetail(row: Pick<BankImportRow, 'description' | 'counterparty' | 'merchantCategory'>): string | null {
    const merchantCategory = row.merchantCategory?.trim();
    if (merchantCategory) return merchantCategory;
    const counterparty = row.counterparty?.trim();
    if (!counterparty || row.description == null) return null;
    return comparable(row.description).includes(comparable(counterparty)) ? null : counterparty;
}

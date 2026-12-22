import type { TFunction } from 'i18next';
import type { BankImportStatus, BankPreset, RowStatus } from '../../types/bankImport';
import type { RowRefusal } from '../../utils/reviewSaver';

/** "Revolut" for an import read with a preset (whose mapping name is the preset's code), else the mapping's name. */
export function formatName(t: TFunction, mappingName: string | null, preset: BankPreset | null): string {
    if (preset && (mappingName == null || mappingName === preset)) return t(`bankImport.presets.${preset}`);
    return mappingName ?? '';
}

/** Text and mark of each state; the word is always next to the colour. */
export const IMPORT_STATUS_CLASS: Record<BankImportStatus, string> = {
    REVIEW: 'bg-ink text-bg',
    COMMITTED: 'bg-in-soft text-ink',
    DISCARDED: 'bg-fill text-ink-2',
};

/** The order and colour of the states in the progress bar of a review. */
export const ROW_STATES: readonly { status: RowStatus; filter: 'accepted' | 'skipped' | 'duplicates' | 'pending'; color: string }[] = [
    { status: 'ACCEPTED', filter: 'accepted', color: 'var(--in)' },
    { status: 'SKIPPED', filter: 'skipped', color: 'var(--ink-2)' },
    { status: 'DUPLICATE', filter: 'duplicates', color: 'var(--warn)' },
    { status: 'PENDING', filter: 'pending', color: 'var(--fill-2)' },
];

/** The DOM id of a review row, to scroll it into view. */
export const rowDomId = (id: number) => `bank-row-${id}`;

/** Why the server refused a row's edit, translated when it has a code. */
export function refusalText(t: TFunction, refusal: RowRefusal): string {
    if (refusal.code === 'GONE') return t('bankImport.review.gone');
    if (refusal.code) return t(`errors.codes.${refusal.code}`);
    return refusal.detail;
}

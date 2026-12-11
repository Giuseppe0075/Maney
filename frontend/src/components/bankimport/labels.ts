import type { TFunction } from 'i18next';
import type { BankImportStatus, BankPreset, RowStatus } from '../../types/bankImport';
import type { RowRefusal } from '../../utils/reviewSaver';

/** "Revolut" for an import read with a preset (whose mapping name is the preset's code), else the mapping's name. */
export function formatName(t: TFunction, mappingName: string | null, preset: BankPreset | null): string {
    if (preset && (mappingName == null || mappingName === preset)) return t(`bankImport.presets.${preset}`);
    return mappingName ?? '';
}

export const IMPORT_STATUS_COLOR: Record<BankImportStatus, string> = {
    REVIEW: 'blue',
    COMMITTED: 'teal',
    DISCARDED: 'gray',
};

/** The DOM id of a review row, to scroll it into view. */
export const rowDomId = (id: number) => `bank-row-${id}`;

export const ROW_STATUS_COLOR: Record<RowStatus, string> = {
    PENDING: 'yellow',
    ACCEPTED: 'teal',
    SKIPPED: 'gray',
    DUPLICATE: 'orange',
};

/** Why the server refused a row's edit, translated when it has a code. */
export function refusalText(t: TFunction, refusal: RowRefusal): string {
    if (refusal.code === 'GONE') return t('bankImport.review.gone');
    if (refusal.code) return t(`errors.codes.${refusal.code}`);
    return refusal.detail;
}

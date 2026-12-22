import { useQuery } from '@tanstack/react-query';
import { IconSparkles } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { bankImportsApi } from '../../api/bankImports';
import { transactionsApi } from '../../api/transactions';
import { PATHS } from '../../app/paths';
import type { BankImportRow } from '../../types/bankImport';
import { useFormat } from '../../utils/format';
import { isSure } from '../../utils/jev';
import { TextLink } from '../../ui/Button';
import { cx } from '../../ui/cx';
import { Note } from '../../ui/States';
import type { Review } from './useReview';

const TAG = 'inline-flex shrink-0 items-center rounded-full px-2 py-0.5 text-xs font-semibold';

/**
 * Where a row's category came from (a rule, the last time, or Jev with its probability), or that Jev isn't sure.
 * Nothing once the user picked it or decided the row. `compact`: a sure Jev is only its mark.
 */
export function Origin({ row, review, compact }: { row: BankImportRow; review: Review; compact?: boolean }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    if (row.kind === 'TRANSFER' || row.userDecided) return null;
    const unsure = row.suggestionUnsure && (
        <span className={cx(TAG, 'bg-warn/20')} title={t('bankImport.review.unsureHint')}>
            {t('bankImport.review.unsure')}
        </span>
    );
    const source = row.suggestionSource;
    if (review.categoryTouched.has(row.id) || row.categoryId == null || !source || source === 'NONE') return unsure || null;
    const percent = fmt.fraction(row.suggestionProbability, 0);
    const hint =
        source === 'JEV'
            ? t(isSure(row) ? 'bankImport.review.suggestedHint.JEV_SURE' : 'bankImport.review.suggestedHint.JEV', { percent, fit: fmt.fraction(row.suggestionFit, 0) })
            : t(`bankImport.review.suggestedHint.${source}`);
    if (compact && source === 'JEV' && isSure(row)) {
        return (
            <span role="img" aria-label={hint} title={hint} className="text-ink-2">
                <IconSparkles size={14} />
            </span>
        );
    }
    return (
        <>
            <span className={cx(TAG, 'bg-fill-2')} title={hint}>
                {source === 'JEV' ? t('bankImport.review.suggested.JEV', { percent }) : t(`bankImport.review.suggested.${source}`)}
            </span>
            {unsure}
        </>
    );
}

/** What a possible or certain duplicate matches: a movement, or a row of another import in review. */
export function Match({ row }: { row: BankImportRow }) {
    const { t } = useTranslation();
    if (row.duplicateOf == null && row.otherSideImportId == null) return null;
    const title =
        row.status === 'DUPLICATE' ? 'bankImport.match.duplicateTitle' : row.otherSideImportId != null ? 'bankImport.match.otherSideTitle' : 'bankImport.match.handEnteredTitle';
    return (
        <Note kind="warn" title={t(title)}>
            {row.duplicateOf != null && <MovementMatch id={row.duplicateOf} />}
            {row.otherSideImportId != null && row.otherSideRowId != null && <OtherSide importId={row.otherSideImportId} rowId={row.otherSideRowId} />}
            <p className="mt-1">{t(row.status === 'DUPLICATE' ? 'bankImport.match.duplicateAdvice' : 'bankImport.match.skipAdvice')}</p>
        </Note>
    );
}

function MovementMatch({ id }: { id: number }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { data, error } = useQuery({ queryKey: ['movement', id], queryFn: () => transactionsApi.get(id) });
    return (
        <p className="font-medium text-ink wrap-anywhere">
            {data
                ? [fmt.date(data.date), t(`kinds.${data.kind}`), fmt.money(data.amount, data.currency), data.note].filter(Boolean).join(' · ')
                : error
                  ? t('bankImport.match.transaction', { id })
                  : t('common.loading')}
        </p>
    );
}

function OtherSide({ importId, rowId }: { importId: number; rowId: number }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { data } = useQuery({ queryKey: ['import', importId], queryFn: () => bankImportsApi.get(importId) });
    const other = data?.rows.find(r => r.id === rowId);
    return (
        <p className="text-ink wrap-anywhere">
            {other &&
                `${[t('bankImport.match.otherRow', { row: other.rowNumber, file: data?.fileName ?? t('bankImport.history.noName') }), fmt.date(other.date), fmt.signedMoney(other.amount, other.currency), other.description].filter(Boolean).join(' · ')} `}
            <TextLink to={`${PATHS.import}/${importId}`}>{t('bankImport.match.openImport')}</TextLink>
        </p>
    );
}

import { Fragment } from 'react';
import { IconAlertTriangle, IconCheck, IconPlayerSkipForward } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import type { BankImportRow, RowStatus } from '../../types/bankImport';
import { canAccept } from '../../utils/bankReview';
import { categoryEmoji, categoryPath } from '../../utils/categories';
import { useFormat } from '../../utils/format';
import { cx } from '../../ui/cx';
import { refusalText, rowDomId } from './labels';
import { Origin } from './RowParts';
import type { Review } from './useReview';

interface Props {
    rows: BankImportRow[];
    /** Rows the server just pointed at. */
    marked: ReadonlySet<number>;
    review: Review;
    onOpen: (id: number) => void;
}

/** The statement's rows by day; each can be decided from here or opened. ↑↓ move, A accepts, S skips. */
export function ReviewList({ rows, marked, review, onOpen }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();

    const focusRow = (id: number | undefined) => {
        const node = id == null ? null : document.getElementById(rowDomId(id));
        node?.focus({ preventScroll: true });
        node?.scrollIntoView({ block: 'nearest' });
    };

    return (
        <ol
            aria-label={t('bankImport.review.tableLabel')}
            onKeyDown={event => {
                if (event.ctrlKey || event.metaKey || event.altKey) return;
                const at = rows.findIndex(row => rowDomId(row.id) === (event.target as HTMLElement).id);
                if (at < 0) return;
                const move = event.key === 'ArrowDown' ? 1 : event.key === 'ArrowUp' ? -1 : 0;
                const status: RowStatus | undefined = review.readOnly ? undefined : ({ a: 'ACCEPTED', s: 'SKIPPED' } as const)[event.key.toLowerCase()];
                if (move === 0 && !status) return;
                event.preventDefault();
                if (status && !review.setStatus(rows[at], status)) return onOpen(rows[at].id);
                focusRow(rows[at + (move || 1)]?.id);
            }}
        >
            {rows.map((row, i) => (
                <Fragment key={row.id}>
                    {row.date !== rows[i - 1]?.date && <li className="pt-5 pb-1 text-sm font-semibold text-ink-2">{fmt.weekdayDayMonth(row.date)}</li>}
                    <Row row={row} review={review} marked={marked.has(row.id)} onOpen={() => onOpen(row.id)} />
                </Fragment>
            ))}
        </ol>
    );
}

function Row({ row, review, marked, onOpen }: { row: BankImportRow; review: Review; marked: boolean; onOpen: () => void }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const info = row.categoryId == null ? undefined : review.index.get(row.categoryId);
    const refusal = review.session.refused.get(row.id);
    const other = review.accounts.find(a => a.id === row.transferAccountId);
    const out = row.status === 'SKIPPED' || row.status === 'DUPLICATE';
    const target =
        row.kind !== 'TRANSFER'
            ? info
                ? [categoryEmoji(info), categoryPath(info)].filter(Boolean).join(' ')
                : t('bankImport.review.noCategory')
            : other
              ? t(row.amount < 0 ? 'bankImport.review.transferTo' : 'bankImport.review.transferFrom', { name: other.name })
              : t('bankImport.review.pickAccount');
    const missing = row.kind === 'TRANSFER' ? !other : !info;
    const badge = row.status === 'DUPLICATE' ? 'bankImport.review.alreadyImported' : row.possibleDuplicate ? 'bankImport.review.possibleDuplicate' : null;

    const decide = (status: 'ACCEPTED' | 'SKIPPED') => {
        const on = row.status === status;
        const Icon = status === 'ACCEPTED' ? IconCheck : IconPlayerSkipForward;
        const label = t(status === 'ACCEPTED' ? 'bankImport.review.acceptRow' : 'bankImport.review.skipRow', { row: row.rowNumber });
        return (
            <button
                type="button"
                aria-label={label}
                title={t(status === 'ACCEPTED' ? (canAccept(row) ? 'bankImport.review.acceptKey' : 'bankImport.review.pickAccountFirst') : 'bankImport.review.skipKey')}
                aria-pressed={on}
                onClick={() => !review.setStatus(row, status) && onOpen()}
                className={cx('grid size-10 shrink-0 place-items-center rounded-full transition-colors', on ? (status === 'ACCEPTED' ? 'bg-in text-bg' : 'bg-ink-2 text-bg') : 'bg-fill hover:bg-fill-2')}
            >
                <Icon size={18} />
            </button>
        );
    };

    return (
        <li className={cx('flex items-center gap-2 rounded-2xl', marked && 'bg-warn/12')}>
            <button id={rowDomId(row.id)} type="button" onClick={onOpen} className={cx('-ml-3 flex min-w-0 flex-1 items-center gap-3 rounded-2xl px-3 py-2.5 text-left transition-colors hover:bg-fill', out && 'opacity-65')}>
                <span className="min-w-0 flex-1">
                    <span className={cx('line-clamp-2 font-medium wrap-anywhere', row.status === 'SKIPPED' && 'line-through decoration-ink/40')}>{row.description ?? row.counterparty ?? t('bankImport.review.noDescription')}</span>
                    <span className="mt-0.5 flex flex-wrap items-center gap-x-2 gap-y-1 text-[0.8125rem] text-ink-2">
                        <span className={cx(missing && row.status === 'PENDING' && 'font-semibold text-ink underline decoration-warn decoration-2 underline-offset-3')}>{target}</span>
                        <Origin compact row={row} review={review} />
                        {badge && (
                            <span className="inline-flex items-center gap-1 font-semibold text-ink">
                                <IconAlertTriangle size={13} className="text-warn" />
                                {t(marked ? 'bankImport.review.justMarked' : badge)}
                            </span>
                        )}
                        {row.note && <span className="truncate">{row.note}</span>}
                        {row.tags.map(tag => (
                            <span key={tag}>#{tag}</span>
                        ))}
                    </span>
                    {refusal && <span className="mt-0.5 block text-[0.8125rem] font-semibold text-down">{t('bankImport.review.refused', { reason: refusalText(t, refusal) })}</span>}
                </span>
                <span className={cx('num shrink-0 font-semibold', row.amount > 0 && 'text-up')}>{fmt.signedMoney(row.amount, row.currency)}</span>
            </button>
            {review.readOnly ? (
                <span className="w-24 shrink-0 text-right text-[0.8125rem] font-semibold text-ink-2">{t(`bankImport.rowStatus.${row.status}`)}</span>
            ) : (
                <span className="flex shrink-0 gap-1">
                    {decide('SKIPPED')}
                    {decide('ACCEPTED')}
                </span>
            )}
        </li>
    );
}

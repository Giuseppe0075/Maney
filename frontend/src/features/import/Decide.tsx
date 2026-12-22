import { useEffect, useState } from 'react';
import { AnimatePresence, motion } from 'motion/react';
import { IconArrowLeft, IconArrowRight, IconCheck, IconCopyCheck, IconPlayerSkipForward } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { PATHS } from '../../app/paths';
import { MAX_NOTE_LENGTH, MAX_TAG_LENGTH, MAX_TAGS, type BankImportRow, type RowStatus } from '../../types/bankImport';
import { canAccept, canRemember, changeRow, kindsFor, likeThisOne, splitTooLongTags } from '../../utils/bankReview';
import { categoryEmoji, categoryPath } from '../../utils/categories';
import { useFormat } from '../../utils/format';
import { nextPendingIndex, quickAlternatives, rowDetail } from '../../utils/jev';
import { Button, IconButton, TextLink } from '../../ui/Button';
import { cx } from '../../ui/cx';
import { SelectField, SwitchField, TagsField, TextField } from '../../ui/Field';
import { useIsPhone } from '../../ui/media';
import { Segmented } from '../../ui/Segmented';
import { Note } from '../../ui/States';
import { toast } from '../../ui/toast';
import { CategoryPicker } from '../CategoryPicker';
import { refusalText } from './labels';
import { Match, Origin } from './RowParts';
import type { Review } from './useReview';

/** Keys typed into a text field are the field's, not shortcuts. */
const TEXT_FIELD = 'input, textarea, select, [contenteditable="true"], [role="combobox"]';
/** Arrows also move between a radio group's options. */
const OWNS_ARROWS = `${TEXT_FIELD}, [role="radio"]`;
/** Enter belongs to a button or link, except a choice that is already on: clicking it again would clear it. */
const OWNS_ENTER = 'textarea, a, button:not([aria-pressed="true"]):not([aria-checked="true"]), [aria-expanded="true"]';
const NEARBY = 28;

interface Props {
    review: Review;
    /** The rows to walk, in the list's order when it was opened. */
    order: number[];
    startAt: number;
    onClose: () => void;
    /** Offered at the end, when nothing waits any more. */
    onConfirm: () => void;
}

/** One row at a time, with everything there is to decide about it. Accept and Skip save and move to the next one waiting. */
export function Decide({ review, order, startAt, onClose, onConfirm }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const phone = useIsPhone();
    const { rows, readOnly } = review;
    // null: every row of the walk is decided.
    const [index, setIndex] = useState<number | null>(() => Math.max(0, order.indexOf(startAt)));
    const [direction, setDirection] = useState(1);
    const row = index == null ? undefined : rows.find(r => r.id === order[index]);
    const statusOf = (id: number) => rows.find(r => r.id === id)?.status;
    const allDecided = !readOnly && rows.every(r => r.status !== 'PENDING');
    const finish = allDecided ? onConfirm : onClose;
    const done = order.filter(id => statusOf(id) !== 'PENDING').length;
    const alternatives = row ? quickAlternatives(row, id => review.index.has(id)) : [];

    const go = (next: number | null, step: number) => {
        setDirection(step);
        setIndex(next);
    };
    const back = () => order.length > 0 && go(index == null ? order.length - 1 : Math.max(0, index - 1), -1);
    const forward = () => index != null && index < order.length - 1 && go(index + 1, 1);
    const decide = (status: RowStatus, also: BankImportRow[] = []) => {
        if (!row || index == null || readOnly || !review.setStatus(row, status)) return;
        if (also.length > 0) {
            review.bulk(also.map(other => changeRow(other, { status, ...(status === 'ACCEPTED' && { categoryId: row.categoryId }) })), t('manage.import.sameDone', { count: also.length }));
        }
        const settled = new Set([row.id, ...also.map(other => other.id)]);
        go(nextPendingIndex(order, index, id => !settled.has(id) && statusOf(id) === 'PENDING'), 1);
    };

    // Enter accepts, S skips, the arrows move, 1 to 3 pick another of Jev's guesses. Esc is the panel's own.
    useEffect(() => {
        const onKey = (event: KeyboardEvent) => {
            if (event.defaultPrevented || event.ctrlKey || event.metaKey || event.altKey) return;
            const target = event.target instanceof HTMLElement ? event.target : null;
            const act = (work: () => void) => {
                event.preventDefault();
                work();
            };
            if (event.key === 'Enter') {
                if (!target?.closest(OWNS_ENTER)) act(() => (row ? decide('ACCEPTED') : finish()));
            } else if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
                if (!target?.closest(OWNS_ARROWS)) act(event.key === 'ArrowLeft' ? back : forward);
            } else if (row && !readOnly && !target?.closest(TEXT_FIELD)) {
                if (event.key.toLowerCase() === 's') act(() => decide('SKIPPED'));
                else if (/^[1-3]$/.test(event.key)) {
                    const pick = alternatives[Number(event.key) - 1];
                    if (pick) act(() => review.setCategory(row, pick.categoryId));
                }
            }
        };
        document.addEventListener('keydown', onKey);
        return () => document.removeEventListener('keydown', onKey);
    });

    return (
        <div className="grid min-h-[60vh] grid-rows-[auto_1fr] md:min-h-[calc(100dvh-9rem)]">
            <div className="mb-6 flex items-center gap-3">
                <span role="progressbar" aria-label={t('bankImport.quick.reviewed', { done, total: order.length })} aria-valuemin={0} aria-valuemax={order.length} aria-valuenow={done} className="h-1.5 flex-1 overflow-hidden rounded-full bg-fill-2">
                    <span className="block h-full rounded-full bg-in transition-[width] duration-300" style={{ width: `${order.length ? (done / order.length) * 100 : 100}%` }} />
                </span>
                <span className="num text-sm font-semibold text-ink-2">{t('bankImport.quick.position', { index: row && index != null ? index + 1 : done, total: order.length })}</span>
            </div>
            <AnimatePresence mode="popLayout" initial={false} custom={direction}>
                <motion.div
                    key={row?.id ?? 'end'}
                    className="flex min-w-0 flex-col"
                    initial={{ opacity: 0, x: direction * NEARBY }}
                    animate={{ opacity: 1, x: 0 }}
                    exit={{ opacity: 0, x: direction * -NEARBY }}
                    transition={{ duration: 0.18, ease: 'easeOut' }}
                >
                    {row ? (
                        <Card key={row.id} row={row} review={review} alternatives={alternatives} showKeys={!phone} onSame={also => decide('ACCEPTED', also)} />
                    ) : (
                        <div className="my-auto py-10 text-center">
                            <span className="mx-auto mb-5 grid size-16 place-items-center rounded-full bg-in-soft">
                                <IconCheck size={30} />
                            </span>
                            <p className="mx-auto max-w-sm text-ink-2">{t(allDecided ? 'bankImport.review.allReviewed' : 'bankImport.quick.allDone')}</p>
                        </div>
                    )}
                    <div className="sticky bottom-0 z-10 mt-auto -mx-1 flex items-center gap-2 bg-raised px-1 py-4 max-md:pb-[max(1rem,env(safe-area-inset-bottom))]">
                        <IconButton variant="soft" label={t('bankImport.quick.backKey')} disabled={index === 0} onClick={back} className="size-12">
                            <IconArrowLeft size={19} />
                        </IconButton>
                        {!row ? (
                            <Button variant="solid" size="lg" className="flex-1" onClick={finish} autoFocus>
                                {t(allDecided ? 'bankImport.commit.button' : 'common.close')}
                            </Button>
                        ) : readOnly ? (
                            <IconButton variant="soft" label={t('common.next')} disabled={index === order.length - 1} onClick={forward} className="size-12">
                                <IconArrowRight size={19} />
                            </IconButton>
                        ) : (
                            <>
                                <Button size="lg" className="flex-1" aria-pressed={row.status === 'SKIPPED'} onClick={() => decide('SKIPPED')} title={t('bankImport.quick.skipKey')}>
                                    <IconPlayerSkipForward size={18} />
                                    {t('bankImport.review.skip')}
                                </Button>
                                <Button size="lg" variant="solid" className="flex-1" disabled={!canAccept(row)} onClick={() => decide('ACCEPTED')} title={t('bankImport.quick.acceptKey')}>
                                    <IconCheck size={18} />
                                    {t('bankImport.review.accept')}
                                </Button>
                            </>
                        )}
                    </div>
                </motion.div>
            </AnimatePresence>
            <span className="sr-only" role="status">
                {row ? `${row.description ?? ''} ${fmt.signedMoney(row.amount, row.currency)}` : ''}
            </span>
        </div>
    );
}

function Card({ row, review, alternatives, showKeys, onSame }: { row: BankImportRow; review: Review; alternatives: ReturnType<typeof quickAlternatives>; showKeys: boolean; onSame: (also: BankImportRow[]) => void }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { readOnly, session } = review;
    const refusal = session.refused.get(row.id);
    const category = row.categoryId == null ? undefined : review.index.get(row.categoryId);
    const same = readOnly || !category ? [] : likeThisOne(review.rows, row);
    const remembered = session.remembered.has(row.id);
    const other = review.accounts.find(a => a.id === row.transferAccountId);
    return (
        <div className="grid content-start gap-6 pb-4">
            <div>
                <p className={cx('title num text-4xl md:text-5xl', row.amount > 0 && 'text-up')}>{fmt.signedMoney(row.amount, row.currency)}</p>
                <p className="mt-3 text-lg leading-snug font-semibold wrap-anywhere">{row.description ?? row.counterparty ?? t('bankImport.review.noDescription')}</p>
                <p className="mt-1 text-sm text-ink-2">{[rowDetail(row), fmt.weekdayDayMonth(row.date), review.account?.name, t('bankImport.review.rowNumber', { row: row.rowNumber })].filter(Boolean).join(' · ')}</p>
            </div>
            <Match row={row} />
            {refusal && (
                <Note
                    kind="error"
                    action={
                        !readOnly && (
                            <Button size="sm" onClick={() => session.revert(row.id)}>
                                {t('bankImport.review.revert')}
                            </Button>
                        )
                    }
                >
                    {t('bankImport.review.refused', { reason: refusalText(t, refusal) })}
                </Note>
            )}
            {readOnly ? (
                <div className="grid gap-2">
                    <p>
                        <b className="font-semibold">{t(`kinds.${row.kind}`)}</b>
                        {(category || other) && ` · ${category ? [categoryEmoji(category), categoryPath(category)].filter(Boolean).join(' ') : other?.name}`}
                    </p>
                    {row.note && <p>{t('bankImport.review.notePrefix', { note: row.note })}</p>}
                    {row.tags.length > 0 && <p>{row.tags.map(tag => `#${tag}`).join(' ')}</p>}
                    <p className="text-sm text-ink-2">
                        {t(row.transactionId != null ? 'bankImport.review.booked' : 'bankImport.review.notBooked')} {row.transactionId != null && <TextLink to={PATHS.flows}>{t('shell.rooms.flows')}</TextLink>}
                    </p>
                </div>
            ) : (
                <>
                    <Segmented full label={t('bankImport.review.kind')} value={row.kind} onChange={kind => review.change(row, { kind })} options={kindsFor(row.amount).map(value => ({ value, label: t(`kinds.${value}`) }))} />
                    {row.kind === 'TRANSFER' ? (
                        <SelectField
                            label={t(row.amount < 0 ? 'bankImport.review.transferToLabel' : 'bankImport.review.transferFromLabel')}
                            placeholder={t('bankImport.review.pickAccount')}
                            hint={t('bankImport.review.transferHint')}
                            options={review.transferAccounts.map(a => ({ value: String(a.id), label: a.name }))}
                            value={row.transferAccountId == null ? null : String(row.transferAccountId)}
                            onChange={value => review.change(row, { transferAccountId: Number(value) })}
                        />
                    ) : (
                        <div>
                            {alternatives.length > 0 && (
                                <div role="group" aria-label={t('bankImport.quick.alternatives')} className="mb-3 flex flex-wrap items-center gap-1.5">
                                    <span className="text-[0.8125rem] text-ink-2">{t(row.suggestionSource === 'JEV' ? 'bankImport.quick.alternatives' : 'bankImport.quick.guesses')}</span>
                                    {alternatives.map((alternative, n) => {
                                        const info = review.index.get(alternative.categoryId);
                                        if (!info) return null;
                                        const chosen = row.categoryId === alternative.categoryId;
                                        return (
                                            <button key={alternative.categoryId} type="button" aria-pressed={chosen} onClick={() => review.setCategory(row, alternative.categoryId)} className={cx('h-8 rounded-full border px-3 text-[0.8125rem] font-semibold', chosen ? 'border-ink bg-ink text-bg' : 'border-line hover:bg-fill')}>
                                                {showKeys && <kbd className="mr-1.5 opacity-70">{n + 1}</kbd>}
                                                {[categoryEmoji(info), categoryPath(info), fmt.fraction(alternative.probability, 0)].filter(Boolean).join(' ')}
                                            </button>
                                        );
                                    })}
                                </div>
                            )}
                            <CategoryPicker categories={review.categories} usage={review.usage} value={row.categoryId} onChange={id => review.setCategory(row, id)} beside={<Origin row={row} review={review} />} />
                        </div>
                    )}
                    {same.length > 0 && category && (
                        <button type="button" onClick={() => onSame(same)} className="flex items-center gap-3 rounded-2xl bg-in-soft px-4 py-3 text-left transition-opacity hover:opacity-85">
                            <IconCopyCheck size={20} className="shrink-0" />
                            <span className="min-w-0 text-sm">
                                <b className="block font-semibold">{t('manage.import.same', { count: same.length })}</b>
                                <span className="wrap-anywhere">{t('manage.import.sameNote', { merchant: row.merchant, category: categoryPath(category), amount: fmt.signedMoney(same.reduce((sum, r) => sum + r.amount, row.amount), row.currency) })}</span>
                            </span>
                        </button>
                    )}
                    {canRemember(row) && category && (
                        <SwitchField
                            label={t('bankImport.review.remember', { merchant: row.merchant, category: categoryPath(category) })}
                            hint={t(remembered ? 'bankImport.review.remembered' : 'bankImport.review.rememberHint')}
                            checked={remembered || review.rememberOn.has(row.id)}
                            disabled={remembered}
                            onChange={on => review.setRemember(row, on)}
                        />
                    )}
                    <TextField label={t('bankImport.review.note')} placeholder={row.description ?? undefined} hint={t('bankImport.review.noteHint')} maxLength={MAX_NOTE_LENGTH} value={row.note ?? ''} onChange={value => review.change(row, { note: value || null })} />
                    <TagsField
                        label={t('quickAdd.tags')}
                        suggestions={review.tags}
                        value={row.tags}
                        onChange={tags => {
                            const { kept, tooLong } = splitTooLongTags(tags);
                            if (tooLong.length > 0) toast({ message: t('bankImport.review.tagTooLong', { count: MAX_TAG_LENGTH }), kind: 'note' });
                            review.change(row, { tags: kept.slice(0, MAX_TAGS) });
                        }}
                    />
                </>
            )}
        </div>
    );
}

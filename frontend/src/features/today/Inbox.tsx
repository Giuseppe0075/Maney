import { useState, type FormEvent, type ReactNode } from 'react';
import { AnimatePresence, motion } from 'motion/react';
import { IconAlertTriangle, IconCheck, IconFileImport, IconPencil, IconRepeat } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { errorCode } from '../../api/client';
import { recurringApi } from '../../api/recurring';
import { PATHS } from '../../app/paths';
import { useAccounts, useBudgetProgress, useCategoryIndex, useChanged, useDue, useImports } from '../../data/queries';
import { useApiError, useFormError } from '../../data/useApiError';
import type { DueOccurrence } from '../../types/planning';
import { categoryEmoji } from '../../utils/categories';
import { MONEY_DECIMALS, today, useFormat } from '../../utils/format';
import { isStaleOccurrence, signedRecurringAmount } from '../../utils/planning';
import { Button, ButtonLink, IconButton } from '../../ui/Button';
import { SelectField, TextField } from '../../ui/Field';
import { Sheet } from '../../ui/Sheet';
import { LoadingRows, Note } from '../../ui/States';
import { toast } from '../../ui/toast';
import { AmountField } from '../AmountField';
import { accountOptions, positive, usableAccounts } from '../formTools';

/** What waits for a decision: things due, statements to review, budgets gone over. Empty is the good state. */
export function Inbox({ month }: { month: string }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const changed = useChanged();
    const showError = useApiError();
    const { data: due, isPending: dueLoading } = useDue();
    const { data: imports, isPending: importsLoading } = useImports();
    const { data: budgets } = useBudgetProgress(month);
    const categories = useCategoryIndex();
    const [editing, setEditing] = useState<DueOccurrence | null>(null);
    const [busy, setBusy] = useState<string | null>(null);

    const act = async (item: DueOccurrence, action: 'confirm' | 'skip') => {
        setBusy(`${item.templateId}${item.dueOn}`);
        try {
            await recurringApi[action](item.templateId, item.dueOn);
            toast({ message: t(action === 'confirm' ? 'today.inbox.confirmed' : 'today.inbox.skipped', { name: item.name }) });
            await changed();
        } catch (err) {
            // Settled from another device in the meantime: read the list again and say so.
            if (isStaleOccurrence(errorCode(err))) void changed();
            const message = showError(err);
            if (message) toast({ kind: 'error', message });
        } finally {
            setBusy(null);
        }
    };

    if (dueLoading || importsLoading) return <LoadingRows rows={2} />;
    const waiting = (imports ?? []).filter(i => i.status === 'REVIEW');
    const over = (budgets?.budgets ?? []).filter(b => b.status === 'OVER');
    const nothing = !due?.due.length && waiting.length === 0 && over.length === 0;

    return (
        <>
            {nothing && (
                <p className="flex items-center gap-3 rounded-2xl bg-fill px-4 py-4 text-[0.9375rem] font-medium">
                    <IconCheck size={20} className="text-up" />
                    {t('today.inbox.empty')}
                </p>
            )}
            <ul className="grid">
                <AnimatePresence initial={false}>
                    {due?.due.map(item => {
                        const key = `${item.templateId}${item.dueOn}`;
                        const emoji = categoryEmoji(item.categoryId == null ? undefined : categories.get(item.categoryId));
                        const signed = signedRecurringAmount(item.kind, item.amount);
                        return (
                            <Row key={key} icon={emoji ?? <IconRepeat size={18} />} title={item.name} detail={`${item.problem ?? fmt.weekdayDayMonth(item.dueOn)} · ${signed == null ? fmt.money(item.amount, item.currency) : fmt.signedMoney(signed, item.currency)}`}>
                                <IconButton label={t('today.inbox.change', { name: item.name })} onClick={() => setEditing(item)}>
                                    <IconPencil size={17} />
                                </IconButton>
                                <Button size="sm" disabled={busy != null} onClick={() => void act(item, 'skip')}>
                                    {t('today.inbox.skip')}
                                </Button>
                                <Button size="sm" variant="solid" busy={busy === key} onClick={() => void act(item, 'confirm')}>
                                    {t('today.inbox.confirm')}
                                </Button>
                            </Row>
                        );
                    })}
                    {waiting.map(item => (
                        <Row
                            key={`import${item.id}`}
                            icon={<IconFileImport size={18} />}
                            title={t('today.inbox.import')}
                            detail={item.counts.pending > 0 ? t('today.inbox.importRows', { count: item.counts.pending }) : t('today.inbox.importReady')}
                        >
                            <ButtonLink size="sm" variant="solid" to={`${PATHS.import}/${item.id}`}>
                                {t('today.inbox.review')}
                            </ButtonLink>
                        </Row>
                    ))}
                    {over.map(item => (
                        <Row
                            key={`budget${item.budgetId}`}
                            icon={item.emoji ?? <IconAlertTriangle size={18} className="text-warn" />}
                            title={t('today.inbox.budget', { name: item.name ?? t('budgets.total') })}
                            detail={t('budgets.over', { amount: fmt.money(-item.remaining) })}
                        >
                            <ButtonLink size="sm" to={item.categoryId == null ? PATHS.flows : `${PATHS.flows}?p=${month}&category=${item.categoryId}`}>
                                {t('today.inbox.see')}
                            </ButtonLink>
                        </Row>
                    ))}
                </AnimatePresence>
            </ul>
            {due && due.autoPosted.length > 0 && (
                <Note className="mt-3" title={t('today.inbox.autoPosted', { count: due.autoPosted.length })}>
                    {due.autoPosted.map(o => `${o.name} (${fmt.money(o.amount, o.currency)}, ${fmt.dayShort(o.dueOn)})`).join(' · ')}
                </Note>
            )}
            <Sheet open={editing != null} onClose={() => setEditing(null)} title={editing?.name ?? ''} description={editing ? t('today.inbox.dueOn', { date: fmt.weekdayDayMonth(editing.dueOn) }) : undefined}>
                {editing && <ConfirmForm key={`${editing.templateId}${editing.dueOn}`} item={editing} onDone={() => setEditing(null)} />}
            </Sheet>
        </>
    );
}

function Row({ icon, title, detail, children }: { icon: ReactNode; title: string; detail: string; children: ReactNode }) {
    return (
        <motion.li layout exit={{ opacity: 0, x: 40 }} transition={{ duration: 0.25 }} className="flex flex-wrap items-center gap-x-3 gap-y-2 border-b border-line py-3 last:border-0">
            <span aria-hidden className="grid size-10 shrink-0 place-items-center rounded-full bg-fill">
                {icon}
            </span>
            <span className="min-w-40 flex-1">
                <span className="block font-semibold">{title}</span>
                <span className="num block text-sm text-ink-2">{detail}</span>
            </span>
            <span className="flex items-center gap-1.5 max-sm:w-full max-sm:justify-end">{children}</span>
        </motion.li>
    );
}

/** Records a due occurrence with another amount, date, account or note. */
function ConfirmForm({ item, onDone }: { item: DueOccurrence; onDone: () => void }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const changed = useChanged();
    const toFormError = useFormError();
    const { data: accounts } = useAccounts();
    const [amount, setAmount] = useState(() => fmt.moneyInput(item.amount));
    const [date, setDate] = useState(item.dueOn);
    const [accountId, setAccountId] = useState(String(item.accountId));
    const [note, setNote] = useState(item.note ?? '');
    const [errors, setErrors] = useState<Record<string, string>>({});
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        const { value, tooPrecise } = positive(amount, fmt.locale, MONEY_DECIMALS);
        if (value == null) {
            setErrors({ amount: tooPrecise ? t('errors.tooManyDecimals', { count: MONEY_DECIMALS }) : t('quickAdd.invalidAmount') });
            return;
        }
        setBusy(true);
        try {
            await recurringApi.confirm(item.templateId, item.dueOn, { amount: value, date: date || null, accountId: Number(accountId), note: note.trim() || null });
            toast({ message: t('today.inbox.confirmed', { name: item.name }) });
            void changed();
            onDone();
        } catch (err) {
            const result = toFormError(err);
            if (result) {
                setErrors(result.fieldErrors);
                setError(result.message);
            }
        } finally {
            setBusy(false);
        }
    };

    return (
        <form onSubmit={submit} noValidate className="grid gap-6">
            <AmountField autoFocus label={t('quickAdd.amount')} value={amount} onChange={setAmount} currency={item.currency} error={errors.amount} />
            <TextField label={t('quickAdd.date')} type="date" max={today()} value={date} onChange={setDate} error={errors.date} />
            <SelectField label={t('quickAdd.account')} options={accountOptions(usableAccounts(accounts, [item.accountId]))} value={accountId} onChange={setAccountId} error={errors.accountId} />
            <TextField label={t('quickAdd.note')} maxLength={255} value={note} onChange={setNote} error={errors.note} />
            {error && <Note kind="error">{error}</Note>}
            <Button type="submit" variant="solid" size="lg" busy={busy}>
                {t('today.inbox.confirm')}
            </Button>
        </form>
    );
}

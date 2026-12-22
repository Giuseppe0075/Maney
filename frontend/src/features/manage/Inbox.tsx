import { useState, type FormEvent, type ReactNode } from 'react';
import { AnimatePresence, motion } from 'motion/react';
import { IconFileImport, IconPencil, IconRepeat } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { errorCode } from '../../api/client';
import { recurringApi } from '../../api/recurring';
import { PATHS } from '../../app/paths';
import { useAccounts, useCategoryIndex, useChanged, useWaiting } from '../../data/queries';
import { useApiError, useFormError } from '../../data/useApiError';
import type { DueOccurrence } from '../../types/planning';
import { categoryEmoji } from '../../utils/categories';
import { MONEY_DECIMALS, today, useFormat } from '../../utils/format';
import { isStaleOccurrence, signedRecurringAmount } from '../../utils/planning';
import { Button, ButtonLink, IconButton } from '../../ui/Button';
import { SelectField, TextField } from '../../ui/Field';
import { Sheet } from '../../ui/Sheet';
import { Section } from '../../ui/Section';
import { Note } from '../../ui/States';
import { toast } from '../../ui/toast';
import { AmountField } from '../AmountField';
import { accountOptions, positive, usableAccounts } from '../formTools';

/** What waits for the user: recurring entries due and bank statements to review. Not there when nothing waits. */
export function Inbox() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const changed = useChanged();
    const showError = useApiError();
    const { due, autoPosted, imports, count } = useWaiting();
    const categories = useCategoryIndex();
    const [editing, setEditing] = useState<DueOccurrence | null>(null);
    const [busy, setBusy] = useState<string | null>(null);

    const act = async (item: DueOccurrence, action: 'confirm' | 'skip') => {
        setBusy(`${item.templateId}${item.dueOn}`);
        try {
            await recurringApi[action](item.templateId, item.dueOn);
            toast({ message: t(action === 'confirm' ? 'manage.inbox.confirmed' : 'manage.inbox.skipped', { name: item.name }) });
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

    if (count === 0 && autoPosted.length === 0) return null;
    return (
        <Section title={t('manage.inbox.title')}>
            <ul className="grid">
                <AnimatePresence initial={false}>
                    {due.map(item => {
                        const key = `${item.templateId}${item.dueOn}`;
                        const emoji = categoryEmoji(item.categoryId == null ? undefined : categories.get(item.categoryId));
                        const signed = signedRecurringAmount(item.kind, item.amount);
                        return (
                            <Row key={key} icon={emoji ?? <IconRepeat size={18} />} title={item.name} detail={`${item.problem ?? fmt.weekdayDayMonth(item.dueOn)} · ${signed == null ? fmt.money(item.amount, item.currency) : fmt.signedMoney(signed, item.currency)}`}>
                                <IconButton label={t('manage.inbox.change', { name: item.name })} onClick={() => setEditing(item)}>
                                    <IconPencil size={17} />
                                </IconButton>
                                <Button size="sm" disabled={busy != null} onClick={() => void act(item, 'skip')}>
                                    {t('manage.inbox.skip')}
                                </Button>
                                <Button size="sm" variant="solid" busy={busy === key} onClick={() => void act(item, 'confirm')}>
                                    {t('manage.inbox.confirm')}
                                </Button>
                            </Row>
                        );
                    })}
                    {imports.map(item => (
                        <Row
                            key={`import${item.id}`}
                            icon={<IconFileImport size={18} />}
                            title={t('manage.inbox.import')}
                            detail={item.counts.pending > 0 ? t('manage.inbox.importRows', { count: item.counts.pending }) : t('manage.inbox.importReady')}
                        >
                            <ButtonLink size="sm" variant="solid" to={`${PATHS.import}/${item.id}`}>
                                {t('manage.inbox.review')}
                            </ButtonLink>
                        </Row>
                    ))}
                </AnimatePresence>
            </ul>
            {autoPosted.length > 0 && (
                <Note className="mt-3" title={t('manage.inbox.autoPosted', { count: autoPosted.length })}>
                    {autoPosted.map(o => `${o.name} (${fmt.money(o.amount, o.currency)}, ${fmt.dayShort(o.dueOn)})`).join(' · ')}
                </Note>
            )}
            <Sheet open={editing != null} onClose={() => setEditing(null)} title={editing?.name ?? ''} description={editing ? t('manage.inbox.dueOn', { date: fmt.weekdayDayMonth(editing.dueOn) }) : undefined}>
                {editing && <ConfirmForm key={`${editing.templateId}${editing.dueOn}`} item={editing} onDone={() => setEditing(null)} />}
            </Sheet>
        </Section>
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

    const destination = accounts?.find(a => a.id === item.toAccountId)?.name;

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        if (busy) return;
        if (accountId === String(item.toAccountId)) {
            setErrors({ accountId: t('quickAdd.sameAccount') });
            return;
        }
        const { value, tooPrecise } = positive(amount, fmt.locale, MONEY_DECIMALS);
        if (value == null) {
            setErrors({ amount: tooPrecise ? t('errors.tooManyDecimals', { count: MONEY_DECIMALS }) : t('quickAdd.invalidAmount') });
            return;
        }
        setBusy(true);
        try {
            await recurringApi.confirm(item.templateId, item.dueOn, { amount: value, date: date || null, accountId: Number(accountId), note: note.trim() || null });
            toast({ message: t('manage.inbox.confirmed', { name: item.name }) });
            void changed();
            onDone();
        } catch (err) {
            if (isStaleOccurrence(errorCode(err))) void changed();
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
            <AmountField autoFocus label={t('quickAdd.amount')} value={amount} onChange={setAmount} currency={accounts?.find(a => String(a.id) === accountId)?.currency ?? item.currency} error={errors.amount} />
            <TextField label={t('quickAdd.date')} type="date" max={today()} value={date} onChange={setDate} error={errors.date} />
            <SelectField label={t(item.toAccountId == null ? 'quickAdd.account' : 'quickAdd.from')} hint={destination && `${t('quickAdd.to')}: ${destination}`} options={accountOptions(usableAccounts(accounts, [item.accountId]))} value={accountId} onChange={setAccountId} error={errors.accountId} />
            <TextField label={t('quickAdd.note')} maxLength={255} value={note} onChange={setNote} error={errors.note} />
            {error && <Note kind="error">{error}</Note>}
            <Button type="submit" variant="solid" size="lg" busy={busy}>
                {t('manage.inbox.confirm')}
            </Button>
        </form>
    );
}

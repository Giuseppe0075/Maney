import { useRef, useState, type FormEvent } from 'react';
import { IconRepeat, IconTrash } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { transactionsApi } from '../api/transactions';
import { useCompose, type Draft } from '../app/compose';
import { useAccounts, useCategories, useCategoryUsage, useChanged, useTags } from '../data/queries';
import { useFormError } from '../data/useApiError';
import { visibleNote, type Transaction, type TransactionKind, type TransactionRequest } from '../types/ledger';
import { indexCategories } from '../utils/categories';
import { MONEY_DECIMALS, addDays, today, useFormat } from '../utils/format';
import { isRecurringKind, templateFromTransaction } from '../utils/planning';
import { readStorage, writeStorage } from '../utils/storage';
import { Button } from '../ui/Button';
import { confirm } from '../ui/confirm';
import { SelectField, SwitchField, TagsField, TextField } from '../ui/Field';
import { Note } from '../ui/States';
import { toast } from '../ui/toast';
import { AmountField } from './AmountField';
import { CategoryPicker } from './CategoryPicker';
import { accountOptions, defaultAccount, positive, usableAccounts } from './formTools';

export type MovementKind = Extract<TransactionKind, 'EXPENSE' | 'INCOME' | 'TRANSFER' | 'ADJUSTMENT'>;

const LAST_ACCOUNT_KEY = 'maney.quickAdd.account';
const LAST_TRANSFER_TO_KEY = 'maney.quickAdd.transferTo';
const ADD_ANOTHER_KEY = 'maney.quickAdd.addAnother';

interface Props {
    draft: Extract<Draft, { type: 'movement' }>;
    kind: MovementKind;
    onDone: () => void;
}

/** A new expense needs only an amount: account and date are already there and the category is optional. */
export function MovementForm({ draft, kind, onDone }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const compose = useCompose();
    const changed = useChanged();
    const toFormError = useFormError();
    const { data: accounts } = useAccounts();
    const { data: categories } = useCategories();
    const { data: allTags } = useTags();
    const usage = useCategoryUsage();
    const amountRef = useRef<HTMLInputElement>(null);
    const edited = draft.edit;

    const [todayIso] = useState(today);
    const [amount, setAmount] = useState(() => fmt.moneyInput(edited?.amount ?? draft.amount));
    const [categoryId, setCategoryId] = useState<number | null>(edited?.categoryId ?? draft.categoryId ?? null);
    const [accountChoice, setAccountChoice] = useState<string | null>(() => {
        const id = edited?.fromAccountId ?? edited?.toAccountId;
        return id == null ? null : String(id);
    });
    const [toChoice, setToChoice] = useState<string | null>(() =>
        edited?.kind === 'TRANSFER' && edited.toAccountId != null ? String(edited.toAccountId) : null,
    );
    const [date, setDate] = useState(edited?.date ?? draft.date ?? todayIso);
    // A generated adjustment note ("Balance set to …") is not shown, so saving the form drops it.
    const [note, setNote] = useState(edited ? (visibleNote(edited) ?? '') : (draft.note ?? ''));
    const [tags, setTags] = useState<string[]>(edited?.tags ?? []);
    const [addAnother, setAddAnother] = useState(() => readStorage(ADD_ANOTHER_KEY) === 'true');
    const [more, setMore] = useState(tags.length > 0);
    const [errors, setErrors] = useState<Record<string, string>>({});
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const values = JSON.stringify([kind, amount, categoryId, accountChoice, toChoice, date, note, tags]);
    const [openedWith] = useState(values);

    const usable = usableAccounts(accounts, [edited?.fromAccountId, edited?.toAccountId]);
    const accountId = accountChoice ?? defaultAccount(usable, LAST_ACCOUNT_KEY);
    const toId = toChoice ?? defaultAccount(usable, LAST_TRANSFER_TO_KEY, accountId);
    const account = usable.find(a => String(a.id) === accountId);
    const options = accountOptions(usable);
    const raises = edited?.kind === 'ADJUSTMENT' && edited.toAccountId != null;
    const categorized = kind === 'EXPENSE' || kind === 'INCOME';

    const validate = (): TransactionRequest | null => {
        const found: Record<string, string> = {};
        const { value, tooPrecise } = positive(amount, fmt.locale, MONEY_DECIMALS);
        if (tooPrecise) found.amount = t('errors.tooManyDecimals', { count: MONEY_DECIMALS });
        else if (value == null) found.amount = t('quickAdd.invalidAmount');
        if (!accountId) found.fromAccountId = t('quickAdd.chooseAccount');
        if (!date) found.date = t('trades.form.required');
        if (kind === 'TRANSFER') {
            if (!toId) found.toAccountId = t('quickAdd.chooseAccount');
            else if (toId === accountId) found.toAccountId = t('quickAdd.sameAccount');
        }
        setErrors(found);
        if (Object.keys(found).length > 0 || value == null || !accountId) return null;
        const id = Number(accountId);
        return {
            date,
            kind,
            amount: value,
            fromAccountId: kind === 'EXPENSE' || kind === 'TRANSFER' || (kind === 'ADJUSTMENT' && !raises) ? id : null,
            toAccountId: kind === 'INCOME' || (kind === 'ADJUSTMENT' && raises) ? id : kind === 'TRANSFER' ? Number(toId) : null,
            categoryId: categorized ? categoryId : kind === 'ADJUSTMENT' ? (edited?.categoryId ?? null) : null,
            note: note.trim() || null,
            // Keeps an imported "not counted" movement as it was; the API counts the others.
            counted: edited && edited.kind === kind && categorized ? edited.counted : null,
            tags,
        };
    };

    const undo = async (created: Transaction) => {
        try {
            await transactionsApi.delete(created.id);
            void changed();
            toast({ kind: 'note', message: t('quickAdd.undone') });
        } catch {
            toast({ kind: 'error', message: t('quickAdd.undoFailed') });
        }
    };

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        if (busy) return;
        setError(null);
        const body = validate();
        if (!body) return;
        setBusy(true);
        try {
            if (edited) {
                await transactionsApi.update(edited.id, body);
                void changed();
                toast({ message: t('quickAdd.updated') });
                onDone();
                return;
            }
            const created = await transactionsApi.create(body);
            writeStorage(LAST_ACCOUNT_KEY, String(accountId));
            if (kind === 'TRANSFER' && toId) writeStorage(LAST_TRANSFER_TO_KEY, toId);
            void changed();
            toast({
                title: t('quickAdd.saved'),
                message: `${t(`kinds.${created.kind}`)} · ${fmt.money(created.amount, created.currency)}`,
                action: { label: t('common.undo'), onClick: () => void undo(created) },
            });
            if (addAnother) {
                setAmount('');
                setNote('');
                setTags([]);
                setCategoryId(null);
                amountRef.current?.focus();
            } else onDone();
        } catch (err) {
            const result = toFormError(err);
            if (result) {
                setErrors(result.fieldErrors);
                setError(Object.keys(result.fieldErrors).length > 0 ? t('errors.checkFields') : result.message);
            }
        } finally {
            setBusy(false);
        }
    };

    const remove = async () => {
        if (!edited) return;
        const sure = await confirm({
            title: t('quickAdd.deleteTitle'),
            message: t('quickAdd.deleteConfirm', { amount: fmt.money(edited.amount, edited.currency), date: fmt.date(edited.date) }),
            action: t('common.delete'),
            danger: true,
        });
        if (!sure) return;
        try {
            await transactionsApi.delete(edited.id);
            void changed();
            toast({ kind: 'note', message: t('quickAdd.deleted') });
            onDone();
        } catch (err) {
            const result = toFormError(err);
            if (result) setError(result.message);
        }
    };

    /** The same movement as something recurring: its form opens already filled in. */
    const makeRecurring = () => {
        if (!edited) return;
        const category = edited.categoryId == null ? undefined : indexCategories(categories ?? null).get(edited.categoryId)?.category;
        const name = visibleNote(edited) ?? category?.name ?? t(`kinds.${edited.kind}`);
        const template = templateFromTransaction(edited, name, todayIso);
        if (template) compose.open({ type: 'recurring', draft: template, draftFrom: edited.date });
    };

    if (accounts && usable.length === 0) {
        return (
            <Note kind="warn" title={t('quickAdd.noAccounts')}>
                {t('quickAdd.noAccountsDetail')}
            </Note>
        );
    }

    const tagError = Object.entries(errors).find(([key]) => key.startsWith('tags'))?.[1];
    return (
        <form onSubmit={submit} noValidate className="grid gap-6">
            {kind === 'ADJUSTMENT' && <Note title={t('kinds.ADJUSTMENT')}>{t('quickAdd.adjustmentHint')}</Note>}
            <AmountField ref={amountRef} autoFocus label={t('quickAdd.amount')} value={amount} onChange={setAmount} currency={account?.currency} error={errors.amount} />
            {categorized && categories && categories.length > 0 && (
                <CategoryPicker categories={categories} usage={usage} value={categoryId} onChange={setCategoryId} error={errors.categoryId} />
            )}
            <div className="grid gap-x-3 gap-y-5 sm:grid-cols-2">
                <SelectField
                    label={t(kind === 'TRANSFER' ? 'quickAdd.from' : 'quickAdd.account')}
                    options={options}
                    value={accountId}
                    onChange={setAccountChoice}
                    error={errors.fromAccountId ?? (kind === 'TRANSFER' ? undefined : errors.toAccountId)}
                />
                {kind === 'TRANSFER' && <SelectField label={t('quickAdd.to')} options={options} value={toId} onChange={setToChoice} error={errors.toAccountId} />}
                <div className={kind === 'TRANSFER' ? 'sm:col-span-2' : undefined}>
                    <TextField label={t('quickAdd.date')} type="date" value={date} onChange={setDate} error={errors.date} />
                    <div className="mt-2 flex gap-1.5">
                        {([['quickAdd.today', 0], ['quickAdd.yesterday', -1]] as const).map(([label, days]) => {
                            const iso = addDays(todayIso, days);
                            return (
                                <Button key={label} size="sm" variant={date === iso ? 'solid' : 'soft'} className="h-8 px-3 text-xs" aria-pressed={date === iso} onClick={() => setDate(iso)}>
                                    {t(label)}
                                </Button>
                            );
                        })}
                    </div>
                </div>
            </div>
            <TextField label={t('quickAdd.note')} placeholder={t('quickAdd.notePlaceholder')} maxLength={255} value={note} onChange={setNote} error={errors.note} />
            {more ? (
                <TagsField label={t('quickAdd.tags')} placeholder={t('quickAdd.tagsPlaceholder')} suggestions={allTags?.map(tag => tag.name)} value={tags} onChange={setTags} error={tagError} />
            ) : (
                <button type="button" onClick={() => setMore(true)} className="justify-self-start text-sm font-semibold text-ink-2 hover:text-ink">
                    + {t('quickAdd.tags')}
                </button>
            )}
            {error && <Note kind="error">{error}</Note>}
            {!edited && (
                <SwitchField
                    label={t('quickAdd.addAnother')}
                    checked={addAnother}
                    onChange={next => {
                        setAddAnother(next);
                        writeStorage(ADD_ANOTHER_KEY, String(next));
                    }}
                />
            )}
            <div className="flex flex-wrap items-center gap-2">
                <Button type="submit" variant="solid" size="lg" busy={busy} className="flex-1">
                    {t('common.save')}
                </Button>
                {edited && isRecurringKind(edited.kind) && edited.counted && (
                    <Button size="lg" onClick={makeRecurring} disabled={values !== openedWith} title={values !== openedWith ? t('recurring.saveFirst') : undefined}>
                        <IconRepeat size={18} />
                        {t('recurring.makeRecurring')}
                    </Button>
                )}
                {edited && (
                    <Button size="lg" className="px-4 text-down" aria-label={t('common.delete')} title={t('common.delete')} onClick={() => void remove()}>
                        <IconTrash size={19} />
                    </Button>
                )}
            </div>
        </form>
    );
}

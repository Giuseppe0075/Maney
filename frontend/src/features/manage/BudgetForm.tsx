import { useMemo, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { budgetsApi } from '../../api/budgets';
import { ApiError, errorCode } from '../../api/client';
import { useCategories } from '../../data/queries';
import { useSubmit } from '../../data/useSubmit';
import type { Budget } from '../../types/planning';
import { withEmoji } from '../../utils/categories';
import { MONEY_DECIMALS, addMonths, parseDecimal, useFormat } from '../../utils/format';
import { Button } from '../../ui/Button';
import { ComboField, SwitchField, TextField } from '../../ui/Field';
import { Note } from '../../ui/States';
import { toast } from '../../ui/toast';

const TOTAL = 'total';
/** Months offered around the one on screen. */
const BACK = 36;
const AHEAD = 24;

export interface BudgetDraft {
    categoryId: number | null;
    amount: number;
}

export function BudgetForm({ budget, draft, month, onDone }: { budget?: Budget; draft?: BudgetDraft; month: string; onDone: () => void }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const form = useSubmit();
    const { data: categories } = useCategories();
    const start = budget ?? draft;
    const [category, setCategory] = useState<string | null>(start ? (start.categoryId == null ? TOTAL : String(start.categoryId)) : null);
    const [amount, setAmount] = useState(() => (start ? fmt.moneyInput(start.amount) : ''));
    const [from, setFrom] = useState<string | null>(budget?.fromMonth ?? month);
    const [to, setTo] = useState<string | null>(budget?.toMonth ?? null);
    const [rollover, setRollover] = useState(budget?.rollover ?? false);

    const months = useMemo(() => {
        const first = [addMonths(month, -BACK), budget?.fromMonth ?? month].sort()[0];
        const last = [addMonths(month, AHEAD), budget?.toMonth ?? month].sort()[1];
        const list: { value: string; label: string }[] = [];
        for (let m = last; m >= first; m = addMonths(m, -1)) list.push({ value: m, label: fmt.month(m) });
        return list;
    }, [month, budget, fmt]);

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        const parsed = parseDecimal(amount, fmt.locale, MONEY_DECIMALS);
        const done = await form.submit(
            {
                categoryId: category == null ? t('budgets.form.chooseCategory') : undefined,
                amount: parsed.error === 'tooManyDecimals' ? t('errors.tooManyDecimals', { count: MONEY_DECIMALS }) : parsed.value == null || parsed.value <= 0 ? t('quickAdd.invalidAmount') : undefined,
                fromMonth: from ? undefined : t('budgets.form.pickMonth'),
                toMonth: from && to && to < from ? t('budgets.form.toBeforeFrom') : undefined,
            },
            ['categoryId', 'amount', 'fromMonth', 'toMonth'],
            () => {
                const body = { categoryId: category === TOTAL ? null : Number(category), amount: parsed.value ?? 0, fromMonth: from ?? month, toMonth: to, rollover };
                return budget ? budgetsApi.update(budget.id, body) : budgetsApi.create(body);
            },
            err => (err instanceof ApiError && err.status === 409 && errorCode(err) == null ? { fromMonth: t('budgets.form.overlap') } : null),
        );
        if (!done) return;
        toast({ message: t('budgets.saved') });
        onDone();
    };

    return (
        <form onSubmit={submit} noValidate className="grid gap-5">
            <ComboField
                label={t('budgets.form.category')}
                placeholder={t('ui.choose')}
                hint={t('budgets.form.categoryHint')}
                options={[{ value: TOTAL, label: t('budgets.form.totalOption') }, ...(categories ?? []).map(c => ({ value: String(c.id), label: withEmoji(c) }))]}
                value={category}
                error={form.fields.categoryId}
                onChange={value => (setCategory(value), form.clear('categoryId'))}
            />
            <TextField label={t('budgets.form.amount')} value={amount} inputMode="decimal" autoComplete="off" suffix="€" error={form.fields.amount} onChange={value => (setAmount(value), form.clear('amount'))} />
            <div className="grid grid-cols-2 items-start gap-4">
                <ComboField label={t('budgets.form.fromMonth')} options={months} value={from} error={form.fields.fromMonth} onChange={value => (setFrom(value), form.clear('fromMonth'))} />
                <ComboField label={t('budgets.form.toMonth')} placeholder={t('budgets.form.noEnd')} clearable options={months} value={to} error={form.fields.toMonth} onChange={value => (setTo(value), form.clear('toMonth'))} />
            </div>
            <SwitchField label={t('budgets.form.rollover')} hint={t('budgets.form.rolloverHint')} checked={rollover} onChange={setRollover} />
            {budget && <p className="text-sm text-ink-2">{t('budgets.form.changeHint')}</p>}
            {form.error && <Note kind="error">{form.error}</Note>}
            <Button type="submit" variant="solid" size="lg" busy={form.busy}>
                {t('common.save')}
            </Button>
        </form>
    );
}

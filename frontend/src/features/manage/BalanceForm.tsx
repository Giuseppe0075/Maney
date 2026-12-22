import { useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { accountsApi } from '../../api/accounts';
import { useSubmit } from '../../data/useSubmit';
import type { Account } from '../../types/ledger';
import { MONEY_DECIMALS, parseDecimal, today, tone, useFormat } from '../../utils/format';
import { Button } from '../../ui/Button';
import { cx } from '../../ui/cx';
import { TextField } from '../../ui/Field';
import { Note } from '../../ui/States';
import { toast } from '../../ui/toast';

/** "On that day the bank said this": records the difference as a correction, never as income or expense. */
export function BalanceForm({ account, suggested, onDone }: { account: Account; suggested?: { value: number; date: string }; onDone: () => void }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const form = useSubmit();
    const [text, setText] = useState(suggested ? fmt.moneyInput(suggested.value) : '');
    const [date, setDate] = useState(suggested?.date ?? today());
    const parsed = parseDecimal(text, fmt.locale, MONEY_DECIMALS);
    const difference = parsed.value != null && !parsed.error && date === today() ? parsed.value - account.balance : null;

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        const done = await form.submit(
            {
                balance: parsed.error === 'tooManyDecimals' ? t('errors.tooManyDecimals', { count: MONEY_DECIMALS }) : parsed.value == null ? t('accounts.balance.invalid') : undefined,
                date: date ? undefined : t('ui.required'),
            },
            ['balance', 'date'],
            () => accountsApi.setBalance(account.id, { balance: parsed.value ?? 0, date }),
        );
        if (!done) return;
        toast({ message: t('accounts.balance.done', { name: account.name, amount: fmt.money(parsed.value, account.currency) }) });
        onDone();
    };

    return (
        <form onSubmit={submit} noValidate className="grid gap-5">
            <p className="text-ink-2">{t('accounts.balance.current', { name: account.name, amount: fmt.money(account.balance, account.currency) })}</p>
            <div className="grid grid-cols-[1fr_auto] items-end gap-2">
                <TextField label={t('accounts.balance.value')} value={text} inputMode="decimal" autoComplete="off" autoFocus suffix={account.currency} error={form.fields.balance} onChange={value => (setText(value), form.clear('balance'))} />
                {/* The phone's number pad has no minus sign. */}
                <Button className="h-12 self-start mt-7" aria-label={t('accounts.balance.flipSign')} title={t('accounts.balance.flipSign')} onClick={() => setText(value => (/^[-−]/.test(value) ? value.slice(1) : `-${value}`))}>
                    ±
                </Button>
            </div>
            <TextField label={t('accounts.balance.date')} type="date" max={today()} value={date} error={form.fields.date} onChange={setDate} />
            {difference != null && Math.abs(difference) >= 0.005 && (
                <p className="num rounded-2xl bg-fill px-4 py-3 text-sm">
                    {t('manage.accounts.difference')} <b className={cx('font-semibold', tone(difference))}>{fmt.signedMoney(difference, account.currency)}</b>
                </p>
            )}
            <p className="text-sm text-ink-2">{t('accounts.balance.explain')}</p>
            {form.error && <Note kind="error">{form.error}</Note>}
            <Button type="submit" variant="solid" size="lg" busy={form.busy}>
                {t('accounts.balance.submit')}
            </Button>
        </form>
    );
}

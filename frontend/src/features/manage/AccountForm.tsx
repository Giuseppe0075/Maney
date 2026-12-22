import { useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { accountsApi } from '../../api/accounts';
import { ApiError, errorCode } from '../../api/client';
import { useSubmit } from '../../data/useSubmit';
import { ACCOUNT_TYPES, type Account, type AccountType } from '../../types/ledger';
import { formatIban, isValidIban, normalizeIban } from '../../utils/iban';
import { Button } from '../../ui/Button';
import { SelectField, TextArea, TextField } from '../../ui/Field';
import { Note } from '../../ui/States';
import { toast } from '../../ui/toast';

export function AccountForm({ account, onDone }: { account?: Account; onDone: () => void }) {
    const { t } = useTranslation();
    const form = useSubmit();
    const [name, setName] = useState(account?.name ?? '');
    const [type, setType] = useState<AccountType>(account?.type ?? 'CHECKING');
    const [currency, setCurrency] = useState(account?.currency ?? 'EUR');
    const [institution, setInstitution] = useState(account?.institution ?? '');
    const [iban, setIban] = useState(account?.iban ? formatIban(account.iban) : '');
    const [note, setNote] = useState(account?.note ?? '');

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        const normalized = normalizeIban(iban);
        const done = await form.submit(
            {
                name: name.trim() ? undefined : t('ui.required'),
                currency: /^[A-Z]{3}$/.test(currency) ? undefined : t('accounts.form.currencyInvalid'),
                iban: normalized && !isValidIban(normalized) ? t('accounts.form.ibanInvalid') : undefined,
            },
            ['name', 'currency', 'iban', 'institution', 'note'],
            () => {
                const body = { name: name.trim(), type, currency, institution: institution.trim() || null, iban: normalized, note: note.trim() || null, archived: account?.archived ?? false };
                return account ? accountsApi.update(account.id, body) : accountsApi.create(body);
            },
            err => {
                if (errorCode(err) === 'IBAN_IN_USE') return { iban: t('errors.codes.IBAN_IN_USE') };
                return err instanceof ApiError && err.status === 409 && errorCode(err) == null ? { name: t('accounts.form.nameConflict') } : null;
            },
        );
        if (!done) return;
        toast({ message: t('accounts.saved', { name: name.trim() }) });
        onDone();
    };

    return (
        <form onSubmit={submit} noValidate className="grid gap-5">
            <TextField label={t('accounts.form.name')} value={name} maxLength={255} autoComplete="off" autoFocus={!account} error={form.fields.name} onChange={value => (setName(value), form.clear('name'))} />
            <div className="grid grid-cols-[1fr_7rem] gap-4">
                <SelectField label={t('accounts.form.type')} value={type} onChange={value => setType(value as AccountType)} options={ACCOUNT_TYPES.map(value => ({ value, label: t(`accountTypes.${value}`) }))} />
                <TextField label={t('accounts.form.currency')} value={currency} maxLength={3} autoComplete="off" error={form.fields.currency} onChange={value => (setCurrency(value.toUpperCase()), form.clear('currency'))} />
            </div>
            <TextField label={t('accounts.form.institution')} value={institution} maxLength={255} autoComplete="off" error={form.fields.institution} onChange={setInstitution} />
            <TextField label={t('accounts.form.iban')} hint={t('accounts.form.ibanHint')} value={iban} maxLength={42} autoComplete="off" spellCheck={false} error={form.fields.iban} onChange={value => (setIban(value.toUpperCase()), form.clear('iban'))} />
            <TextArea label={t('accounts.form.note')} value={note} maxLength={255} rows={2} error={form.fields.note} onChange={setNote} />
            {form.error && <Note kind="error">{form.error}</Note>}
            <Button type="submit" variant="solid" size="lg" busy={form.busy}>
                {t('common.save')}
            </Button>
        </form>
    );
}

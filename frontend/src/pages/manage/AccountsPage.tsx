import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { IconArchive, IconArchiveOff, IconList, IconPencil, IconPlus, IconScale, IconTrash } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { accountsApi } from '../../api/accounts';
import { PATHS } from '../../app/paths';
import { useAccounts } from '../../data/queries';
import { useAction } from '../../data/useAction';
import { useApiError } from '../../data/useApiError';
import { AccountForm } from '../../features/manage/AccountForm';
import { BalanceForm } from '../../features/manage/BalanceForm';
import { Frame } from '../../features/manage/Frame';
import type { Account } from '../../types/ledger';
import { useFormat } from '../../utils/format';
import { formatIban } from '../../utils/iban';
import { Button } from '../../ui/Button';
import { confirm } from '../../ui/confirm';
import { cx } from '../../ui/cx';
import { Menu } from '../../ui/Menu';
import { Sheet } from '../../ui/Sheet';
import { Empty, LoadError, LoadingRows } from '../../ui/States';

type Open = { form: 'edit'; account?: Account } | { form: 'balance'; account: Account };

export function AccountsPage() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const navigate = useNavigate();
    const showError = useApiError();
    const action = useAction();
    const { data, error, refetch } = useAccounts();
    const [open, setOpen] = useState<Open | null>(null);
    const current = data?.filter(a => !a.archived) ?? [];
    const archived = data?.filter(a => a.archived) ?? [];
    const totals = new Map<string, number>();
    current.forEach(a => totals.set(a.currency, (totals.get(a.currency) ?? 0) + a.balance));
    const largest = Math.max(1, ...current.map(a => Math.abs(a.balance)));

    const setArchived = (account: Account, value: boolean) => {
        const { name, type, currency, institution, iban, note } = account;
        void action.run(() => accountsApi.update(account.id, { name, type, currency, institution, iban, note, archived: value }), t(value ? 'accounts.archivedDone' : 'accounts.restored', { name }));
    };
    const remove = async (account: Account) => {
        if (await confirm({ title: t('accounts.deleteTitle'), message: t('accounts.deleteConfirm', { name: account.name }), action: t('common.delete'), danger: true })) {
            await action.run(() => accountsApi.delete(account.id), t('accounts.deleted', { name: account.name }));
        }
    };

    const row = (account: Account) => (
        <li key={account.id} className={cx('grid grid-cols-[1fr_auto_auto] items-center gap-x-4 border-b border-line py-4 last:border-0', account.archived && 'text-ink-2')}>
            <div className="min-w-0">
                <p className="truncate text-[1.0625rem] font-semibold">{account.name}</p>
                <p className="truncate text-sm text-ink-2">{[t(`accountTypes.${account.type}`), account.institution, account.iban && formatIban(account.iban)].filter(Boolean).join(' · ')}</p>
            </div>
            <p className="num text-[1.0625rem] font-semibold">{fmt.money(account.balance, account.currency)}</p>
            <Menu
                label={t('accounts.actionsFor', { name: account.name })}
                actions={[
                    { label: t('accounts.balance.title'), icon: <IconScale size={17} />, onClick: () => setOpen({ form: 'balance', account }) },
                    { label: t('accounts.transactions'), icon: <IconList size={17} />, onClick: () => navigate(`${PATHS.flows}?account=${account.id}#movements`) },
                    { label: t('common.edit'), icon: <IconPencil size={17} />, onClick: () => setOpen({ form: 'edit', account }) },
                    { label: t('accounts.archive'), icon: <IconArchive size={17} />, onClick: () => setArchived(account, true), hidden: account.archived },
                    { label: t('accounts.restore'), icon: <IconArchiveOff size={17} />, onClick: () => setArchived(account, false), hidden: !account.archived },
                    { label: t('common.delete'), icon: <IconTrash size={17} />, onClick: () => void remove(account), danger: true },
                ]}
            />
            {!account.archived && (
                <span aria-hidden className="col-span-full mt-3 h-1.5 rounded-full bg-fill-2">
                    <span className={cx('block h-full rounded-full', account.balance < 0 ? 'bg-out' : 'bg-ink')} style={{ width: `${(Math.abs(account.balance) / largest) * 100}%` }} />
                </span>
            )}
        </li>
    );

    return (
        <Frame
            place="accounts"
            note={data && current.length > 0 ? `${t('accounts.total')}: ${[...totals].map(([currency, sum]) => fmt.money(sum, currency)).join(' + ')}` : undefined}
            action={
                <Button variant="solid" onClick={() => setOpen({ form: 'edit' })}>
                    <IconPlus size={18} />
                    {t('accounts.add')}
                </Button>
            }
        >
            {error && !data ? (
                <LoadError message={showError(error) ?? ''} onRetry={() => void refetch()} />
            ) : !data ? (
                <LoadingRows />
            ) : data.length === 0 ? (
                <Empty title={t('accounts.empty')}>{t('accounts.emptyHint')}</Empty>
            ) : (
                <>
                    <ul>{current.map(row)}</ul>
                    {archived.length > 0 && (
                        <details className="mt-6">
                            <summary className="h-10 font-semibold text-ink-2">{t('accounts.archived', { count: archived.length })}</summary>
                            <ul>{archived.map(row)}</ul>
                        </details>
                    )}
                </>
            )}
            <Sheet open={open?.form === 'edit'} onClose={() => setOpen(null)} title={t(open?.form === 'edit' && open.account ? 'accounts.edit' : 'accounts.add')}>
                {open?.form === 'edit' && <AccountForm account={open.account} onDone={() => setOpen(null)} />}
            </Sheet>
            <Sheet open={open?.form === 'balance'} onClose={() => setOpen(null)} title={t('accounts.balance.title')}>
                {open?.form === 'balance' && <BalanceForm account={open.account} onDone={() => setOpen(null)} />}
            </Sheet>
        </Frame>
    );
}

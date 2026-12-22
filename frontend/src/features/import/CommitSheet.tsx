import { useTranslation } from 'react-i18next';
import type { BankImportRow } from '../../types/bankImport';
import { isUncategorized } from '../../utils/bankReview';
import { useFormat } from '../../utils/format';
import { Button } from '../../ui/Button';
import { Note } from '../../ui/States';

interface Props {
    rows: BankImportRow[];
    busy: boolean;
    onConfirm: () => void;
    onShowPending: () => void;
}

/** What confirming will record, before doing it. */
export function CommitSheet({ rows, busy, onConfirm, onShowPending }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const accepted = rows.filter(r => r.status === 'ACCEPTED');
    const count = (test: (row: BankImportRow) => boolean) => rows.filter(test).length;
    const pending = count(r => r.status === 'PENDING');
    const uncategorized = accepted.filter(isUncategorized).length;
    const currency = rows[0]?.currency ?? 'EUR';
    const total = (list: BankImportRow[]) => Math.round(list.reduce((sum, r) => sum + r.amount, 0) * 100) / 100;
    const lines = (
        [
            ['EXPENSE', 'bankImport.commit.expenses'],
            ['INCOME', 'bankImport.commit.incomes'],
            ['TRANSFER', 'bankImport.commit.transferCount'],
        ] as const
    ).map(([kind, key]) => ({ key, list: accepted.filter(r => r.kind === kind) }));
    return (
        <div className="grid gap-5">
            {pending > 0 ? (
                <Note
                    kind="warn"
                    action={
                        <Button size="sm" onClick={onShowPending}>
                            {t('bankImport.commit.showPending')}
                        </Button>
                    }
                >
                    {t('bankImport.commit.pending', { count: pending })}
                </Note>
            ) : (
                <p>{t('bankImport.commit.intro', { count: accepted.length })}</p>
            )}
            <dl>
                {lines.map(({ key, list }) => (
                    <div key={key} className="flex justify-between gap-4 border-b border-line py-3">
                        <dt>{t(key, { count: list.length })}</dt>
                        <dd className="num font-semibold">{fmt.signedMoney(total(list), currency)}</dd>
                    </div>
                ))}
                <div className="flex justify-between gap-4 py-3 text-lg font-semibold">
                    <dt>{t('manage.import.balanceChange')}</dt>
                    <dd className="num">{fmt.signedMoney(total(accepted), currency)}</dd>
                </div>
            </dl>
            <div className="grid gap-1.5 text-sm text-ink-2">
                <p>{t('bankImport.commit.leftOut', { skipped: count(r => r.status === 'SKIPPED'), duplicates: count(r => r.status === 'DUPLICATE') })}</p>
                {uncategorized > 0 && <p className="font-semibold text-ink">{t('bankImport.commit.uncategorized', { count: uncategorized })}</p>}
                <p>{t('bankImport.commit.final')}</p>
            </div>
            <Button variant="solid" size="lg" busy={busy} disabled={pending > 0} onClick={onConfirm}>
                {t('bankImport.commit.submit', { count: accepted.length })}
            </Button>
        </div>
    );
}

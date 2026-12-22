import { useState } from 'react';
import { IconSparkles } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import type { SuggestResponse } from '../../types/bankImport';
import type { RowIssue } from '../../types/ledger';
import { useFormat } from '../../utils/format';
import { Button } from '../../ui/Button';
import { Sheet } from '../../ui/Sheet';
import { Note } from '../../ui/States';
import { BalanceForm } from '../manage/BalanceForm';
import type { Review } from './useReview';

/** Jev's suggestions on this page: not asked, asking, the last answer, or why the call failed. */
export type JevState =
    | { phase: 'idle' | 'asking' }
    | ({ phase: 'done'; unsure: number } & Omit<SuggestResponse, 'bankImport'>)
    /** `busy`: another call is already running for this import (SUGGESTION_RUNNING), not a failure. */
    | { phase: 'error'; message: string; busy: boolean };

/** Asks Jev for the categories still open, and says what came back. */
export function Jev({ state, eligible, onAsk }: { state: JevState; eligible: number; onAsk: () => void }) {
    const { t } = useTranslation();
    const asking = state.phase === 'asking';
    const left = state.phase === 'done' ? state.notAsked : 0;
    if (eligible === 0 && left === 0 && state.phase === 'idle') return null;
    return (
        <div role="status" className="mb-6 flex flex-wrap items-center gap-x-4 gap-y-3 rounded-2xl bg-fill px-4 py-3.5 text-sm [&_button]:bg-fill-2">
            <IconSparkles size={19} className="shrink-0" />
            <div className="min-w-48 flex-1">
                {state.phase === 'idle' && t('manage.import.jev')}
                {asking && t('bankImport.jev.asking')}
                {state.phase === 'error' && (
                    <>
                        {!state.busy && <b className="block font-semibold">{t('bankImport.jev.failed')}</b>}
                        {state.message}
                    </>
                )}
                {state.phase === 'done' && (
                    <>
                        <p>
                            {state.asked === 0
                                ? t('bankImport.jev.nothingAsked')
                                : state.unsure > 0
                                  ? t('bankImport.jev.resultUnsure', { suggested: state.suggested, asked: state.asked, unsure: state.unsure })
                                  : t('bankImport.jev.result', { suggested: state.suggested, asked: state.asked })}
                        </p>
                        {left > 0 && <p>{t('bankImport.jev.notAsked', { count: left })}</p>}
                        {state.problem && <p className="font-semibold">{state.problem}</p>}
                        {state.failed > 0 && <p>{t('bankImport.jev.failedRows', { count: state.failed })}</p>}
                    </>
                )}
            </div>
            {(eligible > 0 || left > 0) && (
                <Button size="sm" busy={asking} onClick={onAsk}>
                    {t(state.phase === 'idle' ? 'bankImport.jev.ask' : 'bankImport.jev.askAgain')}
                </Button>
            )}
        </div>
    );
}

/** The statement's closing balance against Maney's, once the import is confirmed; a difference can be corrected here. */
export function Reconciliation({ review }: { review: Review }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [open, setOpen] = useState(false);
    const rec = review.imp.reconciliation;
    if (!rec) return null;
    const currency = review.account?.currency;
    const values = { date: fmt.date(rec.date), amount: fmt.money(rec.statementBalance, currency) };
    if (rec.difference == null) return <p className="mb-6 text-sm text-ink-2">{t('bankImport.reconciliation.before', values)}</p>;
    if (rec.difference === 0) return <Note className="mb-6">{t('bankImport.reconciliation.matches', values)}</Note>;
    return (
        <>
            <Note kind="warn" className="mb-6" title={t('bankImport.reconciliation.title')}>
                <p>
                    {t('bankImport.reconciliation.differs', { date: values.date, statement: values.amount, maney: fmt.money(rec.maneyBalance, currency) })}{' '}
                    <b className="font-semibold text-ink">{t('bankImport.reconciliation.difference', { amount: fmt.signedMoney(rec.difference, currency) })}</b>
                </p>
                <p className="mt-1">{t('bankImport.reconciliation.hint')}</p>
                {review.account && (
                    <Button size="sm" className="mt-3" onClick={() => setOpen(true)}>
                        {t('accounts.balance.title')}
                    </Button>
                )}
            </Note>
            <Sheet open={open} onClose={() => setOpen(false)} title={t('accounts.balance.title')}>
                {open && review.account && <BalanceForm account={review.account} suggested={{ value: rec.statementBalance, date: rec.date }} onDone={() => setOpen(false)} />}
            </Sheet>
        </>
    );
}

/** Lines the server could not read, and those it read with a doubt. */
export function FileIssues({ errors, warnings }: { errors: RowIssue[]; warnings: RowIssue[] }) {
    const { t } = useTranslation();
    return (
        <>
            {(
                [
                    ['bankImport.issues.errors', errors],
                    ['bankImport.issues.warnings', warnings],
                ] as const
            ).map(
                ([title, issues]) =>
                    issues.length > 0 && (
                        <details key={title} className="mb-3 rounded-2xl bg-fill px-4 py-3 text-sm">
                            <summary className="font-semibold">
                                {t(title)} ({issues.length})
                            </summary>
                            <ul className="mt-2 grid gap-1 text-ink-2">
                                {issues.map((issue, i) => (
                                    <li key={i}>{issue.row === 0 ? issue.message : t('import.row', { row: issue.row, message: issue.message })}</li>
                                ))}
                            </ul>
                        </details>
                    ),
            )}
        </>
    );
}

import { useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { PATHS } from '../app/paths';
import { useAllTrades, useCashFlow, useHistory, useNetWorth } from '../data/queries';
import { useApiError } from '../data/useApiError';
import { Projection } from '../features/worth/Projection';
import { Recap } from '../features/worth/Recap';
import { SheetComparison } from '../features/worth/SheetComparison';
import { WorthChart } from '../features/worth/WorthChart';
import { monthOf, today, tone, useFormat } from '../utils/format';
import { yearChange } from '../utils/recap';
import { habit } from '../utils/story';
import { allMonths, knownMonths } from '../utils/worth';
import { TextLink } from '../ui/Button';
import { Rolling } from '../ui/Rolling';
import { Section, Swatch } from '../ui/Section';
import { LoadError, LoadingRows, Skeleton } from '../ui/States';

/** "What do I own?": the total and how it got here, what came in, went out and was invested, where it is and where it leads. */
export function WorthPage() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const showError = useApiError();
    const [month] = useState(() => monthOf(today()));
    const worth = useNetWorth();
    const history = useHistory();
    const cash = useCashFlow();
    const trades = useAllTrades();
    const [index, setIndex] = useState<number | null>(null);

    // The recap needs Maney's own months; the totals go further back, as far as the imported sheet does.
    const months = useMemo(() => history.data?.months ?? [], [history.data]);
    const ends = useMemo(() => (history.data ? allMonths(history.data) : []), [history.data]);
    const fromSheet = history.data?.earlier.length ?? 0;
    const known = useMemo(() => (history.data ? knownMonths(history.data.months, history.data.accountsFrom) : []), [history.data]);
    const usual = useMemo(() => (cash.data ? habit(cash.data, month) : null), [cash.data, month]);
    // Up to today's total, so only once Maney has one of its own.
    const thisYear = useMemo(() => (ends.length > fromSheet ? yearChange(ends, month.slice(0, 4)) : null), [ends, fromSheet, month]);

    if (worth.error && !worth.data) {
        return (
            <div className="page py-10">
                <LoadError message={showError(worth.error) ?? ''} onRetry={() => void worth.refetch()} />
            </div>
        );
    }

    const read = index == null ? null : ends[index];
    const data = worth.data;
    const failed = [cash, trades].find(query => query.error && !query.data);
    const shown = read ?? (data && { total: data.total, liquidity: data.liquidity.total, investments: data.investments.marketValue });

    return (
        <>
            <div className="overflow-hidden bg-stage">
                <div className="page pt-6 md:pt-10">
                    <h1 className="stage-2 text-[0.9375rem] font-medium">
                        {read ? `${fmt.month(read.month)}${index != null && index < fromSheet ? ` · ${t('worth.sheet.from')}` : ''}${data?.otherAssets.total ? ` · ${t('worth.withoutAssets')}` : ''}` : t('worth.title')}
                    </h1>
                    <div className="mt-1 flex flex-wrap items-end justify-between gap-x-12 gap-y-5">
                        <div>
                            <p className="display text-[clamp(2.75rem,11vw,5.5rem)]" data-testid="net-worth">
                                {shown ? <Rolling text={fmt.money(shown.total)} /> : <Skeleton className="h-[1em] w-72" />}
                            </p>
                            <p className="num mt-2 min-h-6 text-[1.0625rem] font-medium">
                                {!read && thisYear != null && (
                                    <>
                                        <span className={tone(thisYear)}>{fmt.signedMoney(thisYear)}</span> {t('worth.thisYear')}
                                    </>
                                )}
                            </p>
                        </div>
                        <dl className="flex flex-wrap gap-x-8 gap-y-3 pb-1">
                            <Figure label={t('worth.cash')} color="var(--cash)" value={shown ? fmt.money(shown.liquidity) : null} />
                            <Figure label={t('worth.invested')} color="var(--invested)" value={shown ? fmt.money(shown.investments) : null} />
                            {data && !read && data.otherAssets.total !== 0 && <Figure label={t('manage.assets.title')} value={fmt.money(data.otherAssets.total)} />}
                        </dl>
                    </div>
                </div>
                <div className="mt-6">
                    {history.error ? (
                        <div className="page pb-8">
                            <LoadError message={showError(history.error) ?? ''} onRetry={() => void history.refetch()} />
                        </div>
                    ) : (
                        <WorthChart months={ends} fromSheet={fromSheet} index={index} onIndex={setIndex} />
                    )}
                </div>
            </div>

            <div className="page grid gap-y-16 pt-12 md:pt-16">
                {cash.data && trades.data && history.data ? (
                    <Recap cash={cash.data} trades={trades.data} history={months} month={month} />
                ) : failed ? (
                    <LoadError message={showError(failed.error) ?? ''} onRetry={() => void failed.refetch()} />
                ) : (
                    <Skeleton className="h-64" />
                )}
                <Section title={t('worth.places.title')} action={<TextLink to={PATHS.accounts}>{t('manage.accounts.title')}</TextLink>}>
                    {data ? (
                        <Places
                            rows={[
                                ...data.liquidity.accounts
                                    .filter(a => a.balance !== 0)
                                    .map(a => ({ key: `a${a.accountId}`, name: a.name, value: a.balanceEur, text: fmt.money(a.balance, a.currency), to: `${PATHS.flows}?account=${a.accountId}`, color: 'var(--cash)' })),
                                ...(data.investments.marketValue > 0
                                    ? [{ key: 'inv', name: t('shell.rooms.invest'), value: data.investments.marketValue, text: fmt.money(data.investments.marketValue), to: PATHS.invest, color: 'var(--invested)' }]
                                    : []),
                                ...data.otherAssets.items.map(a => ({ key: `o${a.id}`, name: a.name, value: a.value, text: fmt.money(a.value), to: PATHS.assets, color: 'var(--ink-2)' })),
                            ]}
                            total={data.total}
                        />
                    ) : (
                        <LoadingRows />
                    )}
                </Section>
                <SheetComparison months={known} />
                <Section title={t('worth.plan.title')} note={t('worth.plan.note', { count: usual?.months ?? 0 })}>
                    {data && cash.data && !history.isPending ? (
                        <Projection month={month} history={ends} liquidity={data.liquidity.total} investments={data.investments.marketValue} habit={usual} />
                    ) : (
                        <Skeleton className="h-80" />
                    )}
                </Section>
            </div>
        </>
    );
}

function Figure({ label, value, color }: { label: string; value: string | null; color?: string }) {
    return (
        <div>
            <dt className="stage-2 flex items-center gap-2 text-sm">
                {color && <Swatch color={color} />}
                {label}
            </dt>
            <dd className="num mt-0.5 text-lg font-semibold">{value ?? <Skeleton className="h-6 w-28" />}</dd>
        </div>
    );
}

interface Place {
    key: string;
    name: string;
    /** In euro; null without an exchange rate. */
    value: number | null;
    text: string;
    to: string;
    color: string;
}

function Places({ rows, total }: { rows: Place[]; total: number }) {
    const fmt = useFormat();
    const sorted = [...rows].sort((a, b) => (b.value ?? 0) - (a.value ?? 0));
    return (
        <ul className="grid gap-x-16 md:grid-cols-2">
            {sorted.map(row => {
                const share = row.value != null && total > 0 ? row.value / total : null;
                return (
                    <li key={row.key}>
                        <Link to={row.to} viewTransition className="grid grid-cols-[1fr_auto_3rem] items-baseline gap-x-3 gap-y-2.5 py-3.5 transition-opacity hover:opacity-70">
                            <span className="truncate font-semibold">{row.name}</span>
                            <span className="num font-semibold">{row.text}</span>
                            <span className="num text-right text-sm text-ink-2">{share == null ? '' : fmt.fraction(share, 0)}</span>
                            <span aria-hidden className="col-span-3 h-1.5 overflow-hidden rounded-full bg-fill">
                                <span className="block h-full rounded-full" style={{ width: `${Math.max(0, share ?? 0) * 100}%`, background: row.color }} />
                            </span>
                        </Link>
                    </li>
                );
            })}
        </ul>
    );
}

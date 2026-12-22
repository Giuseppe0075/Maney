import { useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { PATHS } from '../app/paths';
import { useAllMovements, useCashFlow, useHistory, useNetWorth } from '../data/queries';
import { useApiError } from '../data/useApiError';
import { ChangeBridge } from '../features/today/ChangeBridge';
import { Inbox } from '../features/today/Inbox';
import { PaceChart } from '../features/today/PaceChart';
import { Projection } from '../features/today/Projection';
import { WorthChart } from '../features/today/WorthChart';
import { useSession } from '../data/session';
import { addMonths, monthOf, today, tone, useFormat } from '../utils/format';
import { bridge, habit, pace, runway } from '../utils/story';
import { TextLink } from '../ui/Button';
import { cx } from '../ui/cx';
import { Rolling } from '../ui/Rolling';
import { Section, Swatch } from '../ui/Section';
import { Segmented } from '../ui/Segmented';
import { Empty, LoadError, LoadingRows, Skeleton } from '../ui/States';

const SPANS = ['1M', '6M', 'YTD', '1Y', 'ALL'] as const;
type Span = (typeof SPANS)[number];

/** "How am I doing?": what is owned, why it changed, how this month is going, what waits, where it leads. */
export function TodayPage() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const showError = useApiError();
    const { user } = useSession();
    const [todayIso] = useState(today);
    const month = monthOf(todayIso);
    const worth = useNetWorth();
    const history = useHistory();
    const cash = useCashFlow();
    const recent = useAllMovements(`${addMonths(month, -3)}-01`, todayIso);
    const [index, setIndex] = useState<number | null>(null);
    const [since, setSince] = useState<Span | { month: string }>('YTD');

    const months = useMemo(() => history.data?.months ?? [], [history.data]);
    const last = months.length - 1;
    const from = useMemo(() => {
        if (last < 1) return 0;
        const target =
            typeof since === 'object'
                ? since.month
                : since === 'ALL'
                  ? months[0].month
                  : since === 'YTD'
                    ? `${Number(month.slice(0, 4)) - 1}-12`
                    : addMonths(month, since === '1M' ? -1 : since === '6M' ? -6 : -12);
        const found = months.findIndex(m => m.month >= target);
        return Math.min(last - 1, Math.max(0, found));
    }, [months, last, since, month]);
    const change = useMemo(() => (cash.data ? bridge(months, cash.data, from) : null), [months, cash.data, from]);
    const usual = useMemo(() => (cash.data ? habit(cash.data, month) : null), [cash.data, month]);
    const spending = useMemo(() => (recent.data ? pace(recent.data, todayIso) : null), [recent.data, todayIso]);

    if (worth.error && !worth.data) {
        return (
            <div className="page py-10">
                <LoadError message={showError(worth.error) ?? ''} onRetry={() => void worth.refetch()} />
            </div>
        );
    }

    const read = index == null ? null : months[index];
    const data = worth.data;
    const shown = read ?? (data && { total: data.total, liquidity: data.liquidity.total, investments: data.investments.marketValue });
    // While a past month is read the change is up to that month; the server's live total otherwise.
    const base = months[from];
    const delta = read && base ? read.total - base.total : (change ? change.end - change.start : null);
    const lasts = data ? runway(data.liquidity.total, usual) : null;

    return (
        <>
            <div className="overflow-hidden bg-stage">
                <div className="page pt-6 md:pt-10">
                    <h1 className="stage-2 text-[0.9375rem] font-medium">
                        {read ? `${fmt.month(read.month)}${data?.otherAssets.total ? ` · ${t('today.withoutAssets')}` : ''}` : t('today.hello', { name: user.username })}
                    </h1>
                    <div className="mt-1 flex flex-wrap items-end justify-between gap-x-12 gap-y-5">
                        <div>
                            <p className="display text-[clamp(2.75rem,11vw,5.5rem)]" data-testid="net-worth">
                                {shown ? <Rolling text={fmt.money(shown.total)} /> : <Skeleton className="h-[1em] w-72" />}
                            </p>
                            <p className="num mt-2 text-[1.0625rem] font-medium">
                                {delta != null && base ? (
                                    <>
                                        <span className={tone(delta)}>{fmt.signedMoney(delta)}</span> {t('today.since', { month: fmt.month(base.month) })}
                                    </>
                                ) : (
                                    ' '
                                )}
                            </p>
                        </div>
                        <dl className="flex flex-wrap gap-x-8 gap-y-3 pb-1">
                            <Figure label={t('today.cash')} color="var(--cash)" value={shown ? fmt.money(shown.liquidity) : null} />
                            <Figure label={t('today.invested')} color="var(--invested)" value={shown ? fmt.money(shown.investments) : null} />
                            {data && !read && data.otherAssets.total !== 0 && <Figure label={t('manage.assets.title')} value={fmt.money(data.otherAssets.total)} />}
                            {data && !read && data.investments.estimatedTax > 0 && <Figure label={t('today.netOfTax')} value={fmt.money(data.totalNetOfTax)} />}
                        </dl>
                    </div>
                </div>
                <div className="mt-6">
                    {history.error ? (
                        <div className="page pb-8">
                            <LoadError message={showError(history.error) ?? ''} onRetry={() => void history.refetch()} />
                        </div>
                    ) : (
                        <WorthChart months={months} index={index} onIndex={setIndex} from={from} onFrom={i => setSince({ month: months[i].month })} />
                    )}
                </div>
            </div>

            <div className="page grid gap-x-16 gap-y-16 pt-12 md:pt-16 lg:grid-cols-[1.35fr_1fr]">
                <Section
                    title={t('today.bridge.title')}
                    note={change ? t('today.bridge.note', { from: fmt.month(change.from.month) }) : undefined}
                    action={
                        <Segmented
                            size="sm"
                            label={t('today.bridge.span')}
                            value={typeof since === 'object' ? ('' as Span) : since}
                            onChange={setSince}
                            options={SPANS.map(value => ({ value, label: t(`today.spans.${value}`), title: t(`today.spanTitles.${value}`) }))}
                        />
                    }
                >
                    {change ? <ChangeBridge bridge={change} /> : cash.isPending || history.isPending ? <LoadingRows rows={5} /> : <Empty title={t('today.bridge.empty')} />}
                </Section>
                <Section title={t('today.inbox.title')}>
                    <Inbox month={month} />
                </Section>
                <Section title={t('today.pace.title')} note={spending ? <PaceVerdict spending={spending} /> : undefined} action={<TextLink to={`${PATHS.flows}?p=${month}`}>{t('today.pace.more')}</TextLink>}>
                    {spending ? <PaceChart pace={spending} month={month} /> : <Skeleton className="h-64" />}
                </Section>
                <Section title={t('today.places.title')} note={lasts != null && usual ? t('today.places.runway', { count: Math.floor(lasts), expense: fmt.money(usual.expense) }) : undefined}>
                    {data ? (
                        <Places
                            rows={[
                                ...data.liquidity.accounts
                                    .filter(a => a.balance !== 0)
                                    .map(a => ({ key: `a${a.accountId}`, name: a.name, kind: t(`accountTypes.${a.type}`), value: a.balanceEur, text: fmt.money(a.balance, a.currency), to: `${PATHS.flows}?account=${a.accountId}`, color: 'var(--cash)' })),
                                ...(data.investments.marketValue > 0
                                    ? [{ key: 'inv', name: t('shell.rooms.invest'), kind: t('today.places.atMarket'), value: data.investments.marketValue, text: fmt.money(data.investments.marketValue), to: PATHS.invest, color: 'var(--invested)' }]
                                    : []),
                                ...data.otherAssets.items.map(a => ({ key: `o${a.id}`, name: a.name, kind: t('manage.assets.title'), value: a.value, text: fmt.money(a.value), to: PATHS.assets, color: 'var(--ink-2)' })),
                            ]}
                            total={data.total}
                        />
                    ) : (
                        <LoadingRows />
                    )}
                </Section>
                <Section className="lg:col-span-2" title={t('today.plan.title')} note={t('today.plan.note', { count: usual?.months ?? 0 })}>
                    {data && cash.data ? (
                        <Projection month={month} liquidity={data.liquidity.total} investments={data.investments.marketValue} habit={usual} />
                    ) : (
                        <Skeleton className="h-64" />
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

function PaceVerdict({ spending }: { spending: ReturnType<typeof pace> }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const now = spending.current[spending.current.length - 1];
    const usual = spending.usual?.[spending.today - 1];
    if (usual == null) return t('today.pace.noUsual');
    const difference = now - usual;
    return (
        <>
            {t(difference > 0 ? 'today.pace.more_than' : 'today.pace.less_than', { amount: fmt.money(Math.abs(difference)) })} {t('today.pace.basis', { count: spending.months })}
        </>
    );
}

interface Place {
    key: string;
    name: string;
    kind: string;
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
        <ul>
            {sorted.map(row => {
                const share = row.value != null && total > 0 ? row.value / total : null;
                return (
                    <li key={row.key} className="border-b border-line last:border-0">
                        <Link to={row.to} viewTransition className="grid grid-cols-[1fr_auto] items-center gap-x-4 gap-y-2 py-3 transition-opacity hover:opacity-70">
                            <span className="min-w-0">
                                <span className="block truncate font-semibold">{row.name}</span>
                                <span className="block text-sm font-normal text-ink-2">{row.kind}</span>
                            </span>
                            <span className="text-right">
                                <span className="num block font-semibold">{row.text}</span>
                                <span className="num block text-sm font-normal text-ink-2">{share == null ? '' : fmt.fraction(share, 0)}</span>
                            </span>
                            <span aria-hidden className="col-span-2 h-1.5 overflow-hidden rounded-full bg-fill">
                                <span className={cx('block h-full rounded-full')} style={{ width: `${Math.max(0, share ?? 0) * 100}%`, background: row.color }} />
                            </span>
                        </Link>
                    </li>
                );
            })}
        </ul>
    );
}

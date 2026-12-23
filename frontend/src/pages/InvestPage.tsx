import { useMemo, useState } from 'react';
import { IconPlus } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { useCompose } from '../app/compose';
import { PATHS } from '../app/paths';
import { useAllTrades, useExposure, useHistory, useHoldings, useInstruments, usePerformance, usePortfolioHistory } from '../data/queries';
import { useApiError } from '../data/useApiError';
import { useRemembered } from '../data/useRemembered';
import { Exposure } from '../features/invest/Exposure';
import { NetGain } from '../features/invest/NetGain';
import { Positions } from '../features/invest/Positions';
import { ReturnsGrid } from '../features/invest/ReturnsGrid';
import { Targets } from '../features/invest/Targets';
import { TradeRows } from '../features/invest/TradeRows';
import { ValueChart, type ValueMode } from '../features/invest/ValueChart';
import { PORTFOLIO_RANGES, type PortfolioHistoryPoint, type PortfolioRange } from '../types/analysis';
import { gainBetween, pointLabel } from '../utils/analysis';
import { tone, useFormat } from '../utils/format';
import { byYear, monthlyReturns, tooShortForYearly } from '../utils/returns';
import { Button, TextLink } from '../ui/Button';
import { cx } from '../ui/cx';
import { Rolling } from '../ui/Rolling';
import { Section } from '../ui/Section';
import { Segmented } from '../ui/Segmented';
import { Empty, LoadError, LoadingRows, Note, Skeleton } from '../ui/States';

const MODES = ['value', 'gain'] as const;

/** "How are my investments doing?": what they are worth against what was paid, then each part of the answer. */
export function InvestPage() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const showError = useApiError();
    const compose = useCompose();
    const [range, setRange] = useRemembered<PortfolioRange>('maney.view.investRange', PORTFOLIO_RANGES, 'ALL');
    const [mode, setMode] = useRemembered<ValueMode>('maney.view.investMode', MODES, 'value');
    const [index, setIndex] = useState<number | null>(null);
    const [drag, setDrag] = useState<[number, number] | null>(null);
    const holdings = useHoldings();
    const value = usePortfolioHistory({ range });
    const performance = usePerformance();
    const history = useHistory();
    const trades = useAllTrades();
    const exposure = useExposure();
    const { data: instruments } = useInstruments();

    const names = useMemo(() => new Map((instruments ?? []).map(i => [i.id, i.name])), [instruments]);
    const months = useMemo(() => history.data?.months ?? [], [history.data]);
    const years = useMemo(() => (trades.data && months.length > 0 ? byYear(monthlyReturns(months, trades.data), months) : null), [trades.data, months]);

    if (holdings.error && !holdings.data) {
        return (
            <div className="page py-10">
                <LoadError message={showError(holdings.error) ?? ''} onRetry={() => void holdings.refetch()} />
            </div>
        );
    }

    const totals = holdings.data?.totals;
    const open = (holdings.data?.positions ?? []).filter(p => p.quantity > 0).sort((a, b) => (b.marketValue ?? 0) - (a.marketValue ?? 0));
    const closed = (holdings.data?.positions ?? []).filter(p => p.quantity === 0);
    const points = value.data?.points ?? [];
    const point = index == null ? undefined : points[index];
    const last = points[points.length - 1];
    const stretch = drag && points[drag[0]] && points[drag[1]] ? { from: points[drag[0]], to: points[drag[1]] } : null;
    const read = stretch ? gainBetween(stretch.from, stretch.to) : { gain: (point ?? last)?.gain ?? null, returnOnInvested: (point ?? last)?.returnOnInvested ?? null };
    const when = (p: PortfolioHistoryPoint) => (value.data ? pointLabel(value.data, p, fmt) : '');
    const period = performance.data?.total.periods[range === '3M' ? 'ALL' : range];
    const nothing = holdings.data != null && holdings.data.positions.length === 0;
    // Without a price a position is left out of the value: the last trade prices still value the chart.
    const shownValue = point?.value ?? totals?.marketValue ?? null;

    return (
        <>
            <div className="overflow-hidden bg-stage">
                <div className="page pt-6 md:pt-10">
                    <h1 className="stage-2 text-[0.9375rem] font-medium">
                        {stretch ? t('invest.stretch', { from: when(stretch.from), to: when(stretch.to) }) : point ? when(point) : t('invest.title')}
                    </h1>
                    <div className="mt-1 flex flex-wrap items-end justify-between gap-x-12 gap-y-5">
                        <div>
                            <p className="display text-[clamp(2.75rem,11vw,5.5rem)]">
                                {holdings.data ? <Rolling text={fmt.money(stretch ? stretch.to.value : shownValue)} /> : <Skeleton className="h-[1em] w-72" />}
                            </p>
                            <p className="num mt-2 min-h-6 text-[1.0625rem] font-medium">
                                {read.gain != null && (
                                    <>
                                        <span className={tone(read.gain)}>
                                            {fmt.signedMoney(read.gain)} ({fmt.signedFraction(read.returnOnInvested)})
                                        </span>{' '}
                                        {stretch ? t('invest.inStretch') : t(`invest.rangeNames.${range}`)}
                                    </>
                                )}
                            </p>
                        </div>
                        <dl className="flex flex-wrap gap-x-8 gap-y-3 pb-1">
                            <Figure label={t('invest.paid')} mark="dotted" value={totals && fmt.money(stretch?.to.invested ?? point?.invested ?? totals.costBasis)} />
                            {!point && !stretch && <Figure label={t('invest.today')} className={tone(totals?.dayChange)} value={totals && fmt.signedMoney(totals.dayChange)} />}
                            {!point && !stretch && <Figure label={t('invest.netGain')} className={tone(totals?.netGain)} value={totals && fmt.signedMoney(totals.netGain)} />}
                        </dl>
                    </div>
                </div>
                {nothing ? (
                    <div className="page py-16">
                        <p className="mb-5 text-lg">{t('invest.nothing')}</p>
                        <Button variant="solid" onClick={() => compose.open({ type: 'trade' })}>
                            {t('invest.newTrade')}
                        </Button>
                    </div>
                ) : (
                    <>
                        <div className="mt-4">
                            {value.error && !value.data ? (
                                <div className="page py-8">
                                    <LoadError message={showError(value.error) ?? ''} onRetry={() => void value.refetch()} />
                                </div>
                            ) : points.length > 1 && value.data ? (
                                <ValueChart history={value.data} mode={mode} index={index} onIndex={setIndex} drag={drag} onDrag={setDrag} />
                            ) : (
                                <p className="page stage-2 grid h-65 place-items-center">{value.isPending ? '' : t('invest.noPoints')}</p>
                            )}
                        </div>
                        <div className="page flex flex-wrap items-center justify-between gap-3 pt-2 pb-6">
                            <Segmented
                                onStage
                                size="sm"
                                className="max-sm:w-full max-sm:[&_button]:flex-1 max-sm:[&_button]:px-1"
                                label={t('analysis.value.rangeLabel')}
                                value={range}
                                onChange={next => {
                                    setRange(next);
                                    setIndex(null);
                                    setDrag(null);
                                }}
                                options={PORTFOLIO_RANGES.map(option => ({ value: option, label: t(`analysis.ranges.${option}`) }))}
                            />
                            {drag ? (
                                <Button size="sm" variant="stage" onClick={() => setDrag(null)}>
                                    {t('invest.clearStretch')}
                                </Button>
                            ) : (
                                <p className="stage-2 text-sm max-md:hidden">{t('invest.dragHint')}</p>
                            )}
                            <Segmented onStage size="sm" label={t('invest.show')} value={mode} onChange={setMode} options={MODES.map(option => ({ value: option, label: t(`analysis.value.${option}`) }))} />
                        </div>
                    </>
                )}
            </div>

            {!nothing && (
                <div className="page grid gap-x-16 gap-y-16 pt-12 md:pt-16 lg:grid-cols-2">
                    <Section
                        className="lg:col-span-2"
                        title={t('invest.positions')}
                        action={
                            <Button size="sm" onClick={() => compose.open({ type: 'trade' })}>
                                <IconPlus size={16} />
                                {t('invest.newTrade')}
                            </Button>
                        }
                    >
                        {totals && totals.missingPrices > 0 && <Note kind="warn" className="mb-4">{t('allocation.missingPrices', { count: totals.missingPrices })}</Note>}
                        {holdings.data ? <Positions positions={open} months={months} /> : <LoadingRows />}
                        {closed.length > 0 && (
                            <details className="mt-3">
                                <summary className="h-10 text-sm font-semibold text-ink-2">{t('invest.closed', { count: closed.length })}</summary>
                                <ul>
                                    {closed.map(p => (
                                        <li key={p.instrumentId} className="flex justify-between gap-4 border-b border-line py-3 last:border-0">
                                            <TextLink to={`${PATHS.invest}/${p.instrumentId}`}>{p.name}</TextLink>
                                            <span className={cx('num font-medium', tone(p.realizedGain))}>{fmt.signedMoney(p.realizedGain)}</span>
                                        </li>
                                    ))}
                                </ul>
                            </details>
                        )}
                    </Section>

                    <Section className="lg:col-span-2" title={t('invest.returns.title')} note={t('invest.returns.note')}>
                        {years ? years.length > 0 ? <ReturnsGrid years={years} /> : <Empty title={t('invest.noPoints')} /> : <Skeleton className="h-52" />}
                        {period && (
                            <dl className="mt-8 grid gap-6 border-t border-line pt-6 sm:grid-cols-3">
                                <Rate name={t('invest.rates.simple')} help={t('invest.rates.simpleHelp')} value={period.returnOnInvested} />
                                <Rate name={t('invest.rates.twr')} help={t('invest.rates.twrHelp')} value={period.twr} />
                                {period.xirr == null && performance.data && tooShortForYearly(period.from, performance.data.asOf) ? (
                                    <Rate name={t('invest.rates.xirr')} help={t('invest.rates.xirrShort')} />
                                ) : (
                                    <Rate name={t('invest.rates.xirr')} help={t('invest.rates.xirrHelp')} value={period.xirr} />
                                )}
                                <p className="text-sm text-ink-2 sm:col-span-3">{t(range === '3M' ? 'invest.rates.whole' : 'invest.rates.period', { from: fmt.date(period.from) })}</p>
                            </dl>
                        )}
                    </Section>

                    <Section className="lg:col-span-2" title={t('invest.exposure.title')} note={t('invest.exposure.note')}>
                        {exposure.data ? exposure.data.total > 0 ? <Exposure report={exposure.data} /> : <Empty title={t('analysis.breakdown.empty')} /> : <Skeleton className="h-96" />}
                    </Section>

                    <Targets />
                    <Section title={t('invest.net.title')} note={t('invest.net.note')}>
                        {performance.data ? <NetGain total={performance.data.total} /> : <LoadingRows />}
                    </Section>

                    <Section className="lg:col-span-2" title={t('invest.trades')}>
                        {trades.data ? <TradeRows trades={trades.data} names={names} /> : <LoadingRows />}
                    </Section>
                </div>
            )}
        </>
    );
}

function Figure({ label, value, mark, className }: { label: string; value: string | null | undefined; mark?: 'dotted'; className?: string }) {
    return (
        <div>
            <dt className="stage-2 flex items-center gap-2 text-sm">
                {mark && <span aria-hidden className="w-4 border-t-3 border-dotted border-ink" />}
                {label}
            </dt>
            <dd className={cx('num mt-0.5 text-lg font-semibold', className)}>{value ?? <Skeleton className="h-6 w-28" />}</dd>
        </div>
    );
}

/** One return with its explanation; without `value` (not even null) only the explanation. */
function Rate({ name, help, value }: { name: string; help: string; value?: number | null }) {
    const fmt = useFormat();
    return (
        <div>
            <dt className="font-semibold">{name}</dt>
            <dd>
                {value !== undefined && <span className={cx('num title block text-3xl', tone(value))}>{fmt.signedFraction(value)}</span>}
                <span className="mt-1 block text-sm text-ink-2">{help}</span>
            </dd>
        </div>
    );
}

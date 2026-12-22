import { useEffect, useMemo, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { IconArrowLeft, IconMinus, IconPlus } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { instrumentsApi } from '../api/instruments';
import { useCompose } from '../app/compose';
import { PATHS } from '../app/paths';
import { useAllTrades, useHistory, useHoldings, useInstruments } from '../data/queries';
import { useAction } from '../data/useAction';
import { useApiError } from '../data/useApiError';
import { InsideFund } from '../features/invest/InsideFund';
import { PriceChart } from '../features/invest/PriceChart';
import { TaxForm } from '../features/invest/TaxForm';
import { TradeRows } from '../features/invest/TradeRows';
import { DASH, today, tone, useFormat } from '../utils/format';
import { forgetAddress } from '../utils/lastView';
import { taxRatePercent } from '../utils/instruments';
import { priceSource } from '../utils/priceSource';
import { monthEndPrices } from '../utils/returns';
import { Button, ButtonLink } from '../ui/Button';
import { confirm } from '../ui/confirm';
import { cx } from '../ui/cx';
import { Rolling } from '../ui/Rolling';
import { Section } from '../ui/Section';
import { Sheet } from '../ui/Sheet';
import { Empty, LoadError, LoadingRows, Note, Skeleton } from '../ui/States';

/** One instrument: its price with your purchases on it, what it earned, what is inside, and its settings. */
export function InstrumentPage() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const navigate = useNavigate();
    const compose = useCompose();
    const showError = useApiError();
    const action = useAction();
    const id = Number(useParams().id);
    const instruments = useInstruments();
    const holdings = useHoldings();
    const history = useHistory();
    const allTrades = useAllTrades();
    const [index, setIndex] = useState<number | null>(null);
    const [taxOpen, setTaxOpen] = useState(false);
    const [now] = useState(() => Date.now());

    const instrument = instruments.data?.find(i => i.id === id);
    const position = holdings.data?.positions.find(p => p.instrumentId === id);
    const trades = useMemo(() => (allTrades.data ?? []).filter(trade => trade.instrumentId === id), [allTrades.data, id]);
    const price = position?.price ?? null;
    const past = monthEndPrices(history.data?.months ?? [], id).filter(p => p.date < today());
    const prices = price == null ? past : [...past, { date: today(), price }];

    // Or the app would open on this dead end the next time.
    const missing = instruments.data != null && !instrument;
    useEffect(() => {
        if (missing) forgetAddress();
    }, [missing]);

    if (instruments.error && !instruments.data) {
        return (
            <div className="page py-10">
                <LoadError message={showError(instruments.error) ?? ''} onRetry={() => void instruments.refetch()} />
            </div>
        );
    }
    if (missing) {
        return (
            <div className="page py-16">
                <Empty title={t('instrument.missing')} action={<ButtonLink to={PATHS.invest}>{t('instrument.back')}</ButtonLink>} />
            </div>
        );
    }

    const name = instrument ? instrument.name || instrument.isin : '';
    const held = position != null && position.quantity > 0;
    const point = index == null ? undefined : prices[index];
    const sourceName = () => {
        const label = priceSource(instrument?.quote?.source ?? '');
        if (label.key === 'google') return t('instruments.sources.google', { exchange: label.values.exchange });
        return label.key ? t(`instruments.sources.${label.key}`) : label.raw;
    };
    const remove = async () => {
        if (!instrument || !(await confirm({ title: t('instruments.deleteTitle'), message: t('instruments.deleteConfirm', { name }), action: t('instruments.remove'), danger: true }))) return;
        if (await action.run(() => instrumentsApi.delete(instrument.id))) navigate(PATHS.instruments);
    };

    return (
        <>
            <div className="overflow-hidden bg-stage">
                <div className="page pt-4 md:pt-8">
                    <ButtonLink to={PATHS.invest} variant="stage" size="sm">
                        <IconArrowLeft size={16} />
                        {t('nav.investments')}
                    </ButtonLink>
                    <h1 className="title mt-5 max-w-4xl text-2xl md:text-4xl">{instrument ? name : <Skeleton className="h-10 w-96 max-w-full" />}</h1>
                    <p className="stage-2 mt-1.5 text-[0.9375rem]">
                        {instrument && [instrument.symbol, instrument.isin, t(`assetClasses.${instrument.assetClass}`)].filter(Boolean).join(' · ')}
                    </p>
                    <div className="mt-7 flex flex-wrap items-end justify-between gap-x-12 gap-y-5">
                        <div>
                            <p className="stage-2 text-[0.9375rem] font-medium">{point ? t('instrument.priceOn', { date: fmt.date(point.date) }) : held ? t('instrument.worth') : t('instrument.price')}</p>
                            <p className="display text-[clamp(2.5rem,10vw,4.75rem)]">
                                {instrument && holdings.data ? (
                                    <Rolling text={point ? fmt.price(point.price, 'EUR') : held ? fmt.money(position.marketValue) : fmt.price(instrument.quote?.price, instrument.quote?.currency ?? 'EUR')} />
                                ) : (
                                    <Skeleton className="h-[1em] w-64" />
                                )}
                            </p>
                            <p className={cx('num mt-2 min-h-6 text-[1.0625rem] font-medium', tone(position?.unrealizedGain))}>
                                {held && !point && position.unrealizedGain != null && `${fmt.signedMoney(position.unrealizedGain)} (${fmt.signedPct(position.unrealizedGainPct)})`}
                            </p>
                        </div>
                        {held && (
                            <dl className="grid grid-cols-2 gap-x-8 gap-y-3 pb-1 sm:flex">
                                <Fact label={t('instrument.quantity')} value={fmt.quantity(position.quantity)} />
                                <Fact label={t('instrument.average')} dotted value={fmt.price(position.averageCost, 'EUR')} />
                                <Fact label={t('instrument.price')} value={fmt.price(position.price, 'EUR')} />
                                <Fact label={t('invest.today')} value={fmt.signedMoney(position.dayChange)} className={tone(position.dayChange)} />
                            </dl>
                        )}
                    </div>
                </div>
                {prices.length > 1 ? (
                    <>
                        <div className="mt-6">
                            <PriceChart prices={prices} trades={trades} averageCost={held ? position.averageCost : null} index={index} onIndex={setIndex} />
                        </div>
                        <p className="page stage-2 pt-1 pb-6 text-sm">{t('instrument.chartNote')}</p>
                    </>
                ) : (
                    <p className="page stage-2 py-12">{history.isPending ? '' : t('instrument.noPrices')}</p>
                )}
            </div>
            <div className="page grid gap-x-16 gap-y-16 pt-12 md:pt-16 lg:grid-cols-[1.5fr_1fr]">
                {instrument?.pending && <Note className="lg:col-span-2">{t('instruments.pending')}</Note>}
                <Section title={t('instrument.inside')}>{instrument ? <InsideFund id={instrument.id} assetClass={instrument.assetClass} /> : <LoadingRows />}</Section>
                <Section
                    title={t('instrument.settings')}
                    action={
                        <Button size="sm" onClick={() => setTaxOpen(true)} disabled={!instrument}>
                            {t('common.edit')}
                        </Button>
                    }
                >
                    {instrument ? (
                        <>
                            <dl>
                                <Row label={t('instruments.form.tax')} value={`${fmt.toInput(taxRatePercent(instrument.taxRate))}%`} />
                                <Row label={t('instruments.form.taxTreatment')} value={t(`instruments.taxTreatments.${instrument.taxTreatment}`)} />
                                {held && <Row label={t('analysis.gains.estimatedTax')} value={fmt.money(position.estimatedTax)} />}
                                {position && position.realizedGain !== 0 && <Row label={t('invest.net.sold')} value={fmt.signedMoney(position.realizedGain)} />}
                                <Row label={t('instrument.quotedOn')} value={instrument.quote?.source ? sourceName() : (instrument.exchange ?? DASH)} />
                                <Row label={t('instruments.columns.updated')} value={instrument.quote ? fmt.age(instrument.quote.quotedAt, now) : DASH} />
                            </dl>
                            {allTrades.data && trades.length === 0 && (
                                <Button size="sm" variant="danger" className="mt-5" busy={action.busy} onClick={() => void remove()}>
                                    {t('instruments.remove')}
                                </Button>
                            )}
                        </>
                    ) : (
                        <LoadingRows />
                    )}
                </Section>
                <Section
                    className="lg:col-span-2"
                    title={t('invest.trades')}
                    action={
                        <div className="flex gap-2">
                            <Button size="sm" onClick={() => compose.open({ type: 'trade', instrumentId: id, side: 'BUY' })}>
                                <IconPlus size={16} />
                                {t('kinds.BUY')}
                            </Button>
                            {held && (
                                <Button size="sm" onClick={() => compose.open({ type: 'trade', instrumentId: id, side: 'SELL' })}>
                                    <IconMinus size={16} />
                                    {t('kinds.SELL')}
                                </Button>
                            )}
                        </div>
                    }
                >
                    {allTrades.data ? trades.length > 0 ? <TradeRows trades={trades} /> : <Empty title={t('instrument.noTrades')} /> : <LoadingRows />}
                </Section>
            </div>
            <Sheet open={taxOpen} onClose={() => setTaxOpen(false)} title={t('instruments.form.taxTreatment')} description={name}>
                {instrument && <TaxForm instrument={instrument} onDone={() => setTaxOpen(false)} />}
            </Sheet>
        </>
    );
}

function Fact({ label, value, dotted, className }: { label: string; value: string; dotted?: boolean; className?: string }) {
    return (
        <div>
            <dt className="stage-2 flex items-center gap-2 text-sm">
                {dotted && <span aria-hidden className="w-4 border-t-3 border-dotted border-ink" />}
                {label}
            </dt>
            <dd className={cx('num mt-0.5 text-lg font-semibold', className)}>{value}</dd>
        </div>
    );
}

function Row({ label, value }: { label: string; value: string }) {
    return (
        <div className="flex items-baseline justify-between gap-4 border-b border-line py-2.5 last:border-0">
            <dt className="text-ink-2">{label}</dt>
            <dd className="num text-right font-medium">{value}</dd>
        </div>
    );
}

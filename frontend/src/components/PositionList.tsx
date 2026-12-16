import type { ReactNode } from 'react';
import { Accordion, Box, Card, Group, SimpleGrid, Text } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import type { Position } from '../types/investments';
import type { InstrumentPerformance, PeriodKey } from '../types/reports';
import { gainColor, useFormat } from '../utils/format';
import { NUMERIC_CELL } from './charts/style';
import { InfoTip } from './PerformanceTiles';

const PERIODS: readonly PeriodKey[] = ['1W', '1M', 'YTD'];

const isOpen = (p: Position) => p.quantity !== 0;

/** The largest first, then the ones without a price, then the closed ones. */
const bySize = (a: Position, b: Position) =>
    Number(isOpen(b)) - Number(isOpen(a)) || (b.marketValue ?? -1) - (a.marketValue ?? -1);

/** One figure of an open row: its label, the value and a smaller line under it. */
function Detail({ label, value, sub, color }: { label: ReactNode; value: ReactNode; sub?: ReactNode; color?: 'teal' | 'red' }) {
    return (
        <Box miw={0}>
            <Text component="div" size="xs" c="dimmed">
                {label}
            </Text>
            <Text size="sm" fw={500} c={color} style={NUMERIC_CELL}>
                {value}
            </Text>
            {sub && (
                <Text size="xs" c={color ?? 'dimmed'} style={NUMERIC_CELL}>
                    {sub}
                </Text>
            )}
        </Box>
    );
}

/** A smaller line that doesn't take the gain's colour. */
const Dimmed = ({ children }: { children: ReactNode }) => (
    <Text span inherit c="dimmed">
        {children}
    </Text>
);

function PositionDetails({ position: p, perf, now }: { position: Position; perf: InstrumentPerformance | undefined; now: number }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const converted = p.quoteCurrency != null && p.quoteCurrency !== 'EUR' ? `${fmt.price(p.price, 'EUR')} · ` : '';
    return (
        <>
            <SimpleGrid type="container" cols={{ base: 2, '420px': 3, '640px': 5 }} spacing="md" verticalSpacing="sm">
                {isOpen(p) && (
                    <>
                        <Detail
                            label={t('investments.columns.today')}
                            value={fmt.signedPct(p.dayChangePct)}
                            sub={fmt.signedMoney(p.dayChange)}
                            color={gainColor(p.dayChange)}
                        />
                        {PERIODS.map(period => {
                            const entry = perf?.periods[period];
                            return (
                                <Detail
                                    key={period}
                                    label={t(`performance.periods.${period}`)}
                                    value={fmt.signedFraction(entry?.returnOnInvested)}
                                    sub={fmt.signedMoney(entry?.gain)}
                                    color={gainColor(entry?.gain)}
                                />
                            );
                        })}
                    </>
                )}
                <Detail
                    label={<InfoTip label={t('investments.columns.sinceStart')} help={t('investments.sinceStartHelp')} />}
                    value={fmt.signedMoney(perf?.grossGain)}
                    sub={<Dimmed>{t('investments.netShort', { amount: fmt.signedMoney(perf?.netGain) })}</Dimmed>}
                    color={gainColor(perf?.grossGain)}
                />
                {isOpen(p) && (
                    <>
                        <Detail label={t('investments.columns.quantity')} value={fmt.quantity(p.quantity)} />
                        <Detail
                            label={t('investments.columns.price')}
                            value={fmt.price(p.quotePrice, p.quoteCurrency)}
                            sub={converted + (p.quotedAt ? fmt.age(p.quotedAt, now) : t('investments.noQuote'))}
                        />
                        <Detail label={t('investments.columns.avgPrice')} value={fmt.price(p.averageCost, 'EUR')} />
                        <Detail label={t('investments.columns.cost')} value={fmt.money(p.costBasis)} />
                    </>
                )}
                {isOpen(p) && p.realizedGain !== 0 && (
                    <Detail
                        label={t('investments.columns.realized')}
                        value={fmt.signedMoney(p.realizedGain)}
                        sub={p.realizedTaxes !== 0 && <Dimmed>{t('investments.taxes', { amount: fmt.money(p.realizedTaxes) })}</Dimmed>}
                        color={gainColor(p.realizedGain)}
                    />
                )}
            </SimpleGrid>
            <Text size="xs" c="dimmed" mt="sm">
                {p.isin}
                {p.symbol && ` · ${p.symbol}`}
            </Text>
        </>
    );
}

/** One simple row per position: name and weight, value and gain since the purchase. A click opens the other figures. */
export function PositionList({
    positions,
    performance,
    now,
}: {
    positions: Position[];
    performance: ReadonlyMap<number, InstrumentPerformance>;
    now: number;
}) {
    const { t } = useTranslation();
    const fmt = useFormat();
    return (
        <Card withBorder p={0}>
            <Accordion multiple chevronPosition="right" styles={{ item: { '--item-border-color': 'var(--mantine-color-default-border)' } }}>
                {[...positions].sort(bySize).map(p => {
                    const open = isOpen(p);
                    const gain = open ? p.unrealizedGain : p.realizedGain;
                    const note = !open
                        ? t('investments.closed')
                        : p.marketValue == null
                          ? t('investments.noQuote')
                          : t('investments.weight', { weight: fmt.pct(p.weightPct) });
                    return (
                        <Accordion.Item key={p.instrumentId} value={String(p.instrumentId)} opacity={open ? 1 : 0.6}>
                            <Accordion.Control>
                                <Group justify="space-between" wrap="nowrap" gap="md" pr="sm">
                                    <Box miw={0}>
                                        <Text size="sm" fw={600}>
                                            {p.name}
                                        </Text>
                                        <Text size="xs" c="dimmed">
                                            {note}
                                        </Text>
                                    </Box>
                                    <Box ta="right" style={{ flexShrink: 0, ...NUMERIC_CELL }}>
                                        <Text fw={600}>{open ? fmt.money(p.marketValue) : fmt.signedMoney(gain)}</Text>
                                        {!open && (
                                            <Text size="xs" c="dimmed">
                                                {t('investments.columns.realized')}
                                            </Text>
                                        )}
                                        {open && gain != null && (
                                            <Text size="xs" c={gainColor(gain)}>
                                                {fmt.signedPct(p.unrealizedGainPct)} ({fmt.signedMoney(gain)})
                                            </Text>
                                        )}
                                    </Box>
                                </Group>
                            </Accordion.Control>
                            <Accordion.Panel>
                                <PositionDetails position={p} perf={performance.get(p.instrumentId)} now={now} />
                            </Accordion.Panel>
                        </Accordion.Item>
                    );
                })}
            </Accordion>
        </Card>
    );
}

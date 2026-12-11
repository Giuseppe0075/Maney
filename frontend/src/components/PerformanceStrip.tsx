import type { ReactNode } from 'react';
import { Group, Paper, SimpleGrid, Table, Text, Tooltip, UnstyledButton } from '@mantine/core';
import { useMediaQuery } from '@mantine/hooks';
import { IconInfoCircle } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { PERIOD_KEYS, type PerformancePeriod, type PeriodKey } from '../types/reports';
import { gainColor, useFormat } from '../utils/format';
import { NUMERIC_CELL, STICKY_CELL } from './charts/style';

/** A label with an explanation that opens on hover, keyboard focus and touch. */
export function InfoTip({ label, help }: { label: ReactNode; help: string }) {
    return (
        <Tooltip label={help} multiline w={280} withArrow events={{ hover: true, focus: true, touch: true }}>
            <UnstyledButton aria-label={typeof label === 'string' ? `${label}: ${help}` : help} style={{ font: 'inherit', color: 'inherit' }}>
                <Group gap={4} wrap="nowrap" component="span">
                    {label}
                    <IconInfoCircle size={14} stroke={1.6} aria-hidden style={{ opacity: 0.6, flexShrink: 0 }} />
                </Group>
            </UnstyledButton>
        </Tooltip>
    );
}

/** Periods long enough for the return measures to mean something (XIRR is null under 30 days anyway). */
const RETURN_PERIODS: readonly PeriodKey[] = ['YTD', '1Y', 'ALL'];

type Metric = 'gain' | 'gainPct' | 'twr' | 'xirr';

const METRICS: readonly Metric[] = ['gain', 'gainPct', 'twr', 'xirr'];

/**
 * Investment performance per period: gain in € and %, plus TWR and XIRR for the longer periods. On a wide screen the
 * periods are columns, like the sheet's P/L columns; on a phone they are rows, so all four measures fit the width.
 */
export function PerformanceStrip({ periods }: { periods: Record<PeriodKey, PerformancePeriod> }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const isMobile = useMediaQuery('(max-width: 48em)');

    const applies = (key: PeriodKey, metric: Metric) => (metric !== 'twr' && metric !== 'xirr') || RETURN_PERIODS.includes(key);
    const value = (key: PeriodKey, metric: Metric) => (applies(key, metric) ? (periods[key]?.[metric] ?? null) : null);
    const text = (key: PeriodKey, metric: Metric) => {
        if (!applies(key, metric)) return '';
        return metric === 'gain' ? fmt.signedMoney(value(key, metric)) : fmt.signedFraction(value(key, metric));
    };
    const periodLabel = (key: PeriodKey) => (
        <Tooltip
            label={t('performance.since', { date: fmt.date(periods[key]?.from) })}
            withArrow
            events={{ hover: true, focus: true, touch: true }}
        >
            <span>{t(`performance.periods.${key}`)}</span>
        </Tooltip>
    );
    const metricLabel = (metric: Metric) => (
        <InfoTip label={t(`performance.metrics.${metric}`)} help={t(`performance.help.${metric}`)} />
    );
    const valueCell = (key: PeriodKey, metric: Metric) => (
        <Table.Td
            key={`${key}-${metric}`}
            ta="right"
            c={gainColor(value(key, metric))}
            style={NUMERIC_CELL}
            fw={metric === 'gain' ? 600 : 400}
        >
            {text(key, metric)}
        </Table.Td>
    );

    if (isMobile) {
        return (
            <Table verticalSpacing={6} horizontalSpacing={6} fz="xs" withRowBorders>
                <Table.Thead>
                    <Table.Tr>
                        <Table.Th>{t('performance.period')}</Table.Th>
                        {METRICS.map(metric => (
                            <Table.Th key={metric} ta="right">
                                <Group justify="flex-end">{metricLabel(metric)}</Group>
                            </Table.Th>
                        ))}
                    </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                    {PERIOD_KEYS.map(key => (
                        <Table.Tr key={key}>
                            <Table.Th scope="row" fw={600}>
                                {periodLabel(key)}
                            </Table.Th>
                            {METRICS.map(metric => valueCell(key, metric))}
                        </Table.Tr>
                    ))}
                </Table.Tbody>
            </Table>
        );
    }

    return (
        <Table.ScrollContainer minWidth={620}>
            <Table verticalSpacing={6} withRowBorders>
                <Table.Thead>
                    <Table.Tr>
                        <Table.Th style={STICKY_CELL}>
                            <Text span size="xs" c="dimmed" fw={600}>
                                {t('performance.period')}
                            </Text>
                        </Table.Th>
                        {PERIOD_KEYS.map(key => (
                            <Table.Th key={key} ta="right">
                                {periodLabel(key)}
                            </Table.Th>
                        ))}
                    </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                    {METRICS.map(metric => (
                        <Table.Tr key={metric}>
                            <Table.Th scope="row" style={STICKY_CELL} fw={500}>
                                <Text span size="sm">
                                    {metricLabel(metric)}
                                </Text>
                            </Table.Th>
                            {PERIOD_KEYS.map(key => valueCell(key, metric))}
                        </Table.Tr>
                    ))}
                </Table.Tbody>
            </Table>
        </Table.ScrollContainer>
    );
}

/** The dashboard's compact version: gain in € and % for a few periods. */
export function PerformanceTiles({
    periods,
    keys,
}: {
    periods: Record<PeriodKey, PerformancePeriod>;
    keys: readonly PeriodKey[];
}) {
    const { t } = useTranslation();
    const fmt = useFormat();
    return (
        <SimpleGrid cols={{ base: 2, xs: keys.length }} spacing="xs">
            {keys.map(key => {
                const period = periods[key];
                return (
                    <Paper key={key} withBorder p="xs" radius="md">
                        <Tooltip label={t('performance.since', { date: fmt.date(period?.from) })} withArrow>
                            <Text size="xs" c="dimmed" fw={600} tt="uppercase" w="fit-content">
                                {t(`performance.periods.${key}`)}
                            </Text>
                        </Tooltip>
                        <Text fw={700} c={gainColor(period?.gain)}>
                            {fmt.signedMoney(period?.gain)}
                        </Text>
                        <Text size="xs" c={gainColor(period?.gainPct)}>
                            {fmt.signedFraction(period?.gainPct)}
                        </Text>
                    </Paper>
                );
            })}
        </SimpleGrid>
    );
}

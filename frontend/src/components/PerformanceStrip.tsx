import type { ReactNode } from 'react';
import { Group, Paper, SimpleGrid, Stack, Table, Text, Tooltip, UnstyledButton } from '@mantine/core';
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
            <UnstyledButton aria-label={typeof label === 'string' ? `${label}: ${help}` : help} style={{ font: 'inherit', color: 'inherit', textTransform: 'inherit' }}>
                <Group gap={4} wrap="nowrap" component="span">
                    {label}
                    <IconInfoCircle size={14} stroke={1.6} aria-hidden style={{ opacity: 0.6, flexShrink: 0 }} />
                </Group>
            </UnstyledButton>
        </Tooltip>
    );
}

/** Periods long enough for XIRR to mean something (it is null under 30 days anyway). */
const XIRR_PERIODS: readonly PeriodKey[] = ['YTD', '1Y', 'ALL'];

type Metric = 'gain' | 'return' | 'xirr';

/** The return % first: percentages lead, the amount follows. */
const METRICS: readonly Metric[] = ['return', 'gain', 'xirr'];

/**
 * Investment performance per period: return % (the gain over the money put in, so always with the gain's sign), gain in
 * € and, for the longer periods, XIRR. On a wide screen the periods are columns, like the sheet's P/L columns; on a
 * phone they are rows, so the three measures fit the width.
 */
export function PerformanceStrip({ periods }: { periods: Record<PeriodKey, PerformancePeriod> }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const isMobile = useMediaQuery('(max-width: 48em)');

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
    const valueCell = (key: PeriodKey, metric: Metric) => {
        const period = periods[key];
        let color: string | undefined;
        let content: ReactNode;
        if (metric === 'gain') {
            color = gainColor(period?.gain);
            content = fmt.signedMoney(period?.gain);
        } else if (metric === 'return') {
            color = gainColor(period?.returnOnInvested);
            content = fmt.signedFraction(period?.returnOnInvested);
        } else if (XIRR_PERIODS.includes(key)) {
            color = gainColor(period?.xirr);
            content = fmt.signedFraction(period?.xirr);
        }
        return (
            <Table.Td key={`${key}-${metric}`} ta="right" c={color} style={NUMERIC_CELL} fw={metric === 'return' ? 600 : 400}>
                {content}
            </Table.Td>
        );
    };

    return isMobile ? (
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
    ) : (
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

/** The dashboard's compact version: the return % and the gain in € for a few periods. */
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
        <Stack gap={4}>
            {/* Container query: the dashboard widget can be narrow on a wide screen. */}
            <SimpleGrid type="container" cols={{ base: 2, '400px': keys.length }} spacing="xs">
                {keys.map(key => {
                    const period = periods[key];
                    return (
                        <Paper key={key} withBorder p="xs" radius="md">
                            <Tooltip label={t('performance.since', { date: fmt.date(period?.from) })} withArrow>
                                <Text size="xs" c="dimmed" fw={600} tt="uppercase" w="fit-content">
                                    {t(`performance.periods.${key}`)}
                                </Text>
                            </Tooltip>
                            <Text fw={700} c={gainColor(period?.returnOnInvested)}>
                                {fmt.signedFraction(period?.returnOnInvested)}
                            </Text>
                            <Text size="xs" c={gainColor(period?.gain)}>
                                {fmt.signedMoney(period?.gain)}
                            </Text>
                        </Paper>
                    );
                })}
            </SimpleGrid>
            <Text size="xs" c="dimmed" component="div" w="fit-content">
                <InfoTip label={t('performance.onInvested')} help={t('performance.help.return')} />
            </Text>
        </Stack>
    );
}

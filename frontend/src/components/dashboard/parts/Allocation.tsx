import { Group, Stack, Table, Text } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import type { Polled } from '../../../hooks/usePolledLoad';
import type { NetWorth, Performance } from '../../../types/reports';
import { useFormat } from '../../../utils/format';
import { SegmentedBar, SeriesKey } from '../../charts/ChartParts';
import { allocationColor, ALLOCATION_ORDER, NUMERIC_CELL } from '../../charts/style';
import { PATHS } from '../../layout/nav';
import { PerformanceTiles } from '../../PerformanceStrip';
import { SectionCard } from '../../SectionCard';
import { PolledBody } from './Headline';

const DASHBOARD_PERIODS = ['1D', '1M', 'YTD', 'ALL'] as const;

/** Allocation as a thin segmented bar over a list with names, amounts and shares, in a fixed order. */
export function Allocation({ netWorth }: { netWorth: Polled<NetWorth> }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    return (
        <SectionCard title={t('dashboard.allocation.title')}>
            <PolledBody source={netWorth}>
                {data => {
                    const entries = [...data.allocation].sort(
                        (a, b) => ALLOCATION_ORDER.indexOf(a.key) - ALLOCATION_ORDER.indexOf(b.key),
                    );
                    const name = (key: (typeof entries)[number]['key']) => t(`dashboard.allocation.${key}`);
                    const summary = entries.map(e => `${name(e.key)} ${fmt.fraction(e.pct)}`).join(', ');
                    return entries.length === 0 ? (
                        <Text size="sm" c="dimmed">
                            {t('dashboard.allocation.empty')}
                        </Text>
                    ) : (
                        <Stack gap="sm">
                            <SegmentedBar
                                label={t('dashboard.allocation.summary', { parts: summary })}
                                parts={entries.map(e => ({ key: e.key, color: allocationColor(e.key), value: e.value }))}
                            />
                            <Table verticalSpacing={4} withRowBorders={false}>
                                <Table.Tbody>
                                    {entries.map(e => (
                                        <Table.Tr key={e.key}>
                                            <Table.Td px={0}>
                                                <Group gap={8} wrap="nowrap">
                                                    <SeriesKey color={allocationColor(e.key)} />
                                                    <Text size="sm">{name(e.key)}</Text>
                                                </Group>
                                            </Table.Td>
                                            <Table.Td ta="right" w={70} style={NUMERIC_CELL}>
                                                <Text size="sm" fw={600}>
                                                    {fmt.fraction(e.pct)}
                                                </Text>
                                            </Table.Td>
                                            <Table.Td ta="right" px={0} style={NUMERIC_CELL}>
                                                <Text size="sm" c="dimmed">
                                                    {fmt.money(e.value)}
                                                </Text>
                                            </Table.Td>
                                        </Table.Tr>
                                    ))}
                                </Table.Tbody>
                            </Table>
                            {entries.some(e => e.value < 0) && (
                                <Text size="xs" c="dimmed">
                                    {t('dashboard.allocation.negative')}
                                </Text>
                            )}
                        </Stack>
                    );
                }}
            </PolledBody>
        </SectionCard>
    );
}

/** Gain and return of the investments over a few periods, with a link to Investments. */
export function PerformanceCard({ performance }: { performance: Polled<Performance> }) {
    const { t } = useTranslation();
    return (
        <SectionCard title={t('dashboard.performance')} link={{ to: PATHS.investments, label: t('dashboard.performanceDetails') }}>
            {/* After a failed refresh the last figures stay, under the error. */}
            <PolledBody source={performance}>
                {data => <PerformanceTiles periods={data.total.periods} keys={DASHBOARD_PERIODS} />}
            </PolledBody>
        </SectionCard>
    );
}

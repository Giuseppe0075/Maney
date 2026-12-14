import { Badge, Box, Group, Stack, Text, Tooltip } from '@mantine/core';
import { IconArrowDownRight, IconArrowUpRight, IconMinus } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { SeriesKey } from '../charts/ChartParts';
import { allocationColor, NUMERIC_CELL, SERIES_COLOR } from '../charts/style';
import type { AllocationKey } from '../../types/reports';
import type { AllocationItem, AllocationLevel } from '../../types/planning';
import { useFormat } from '../../utils/format';
import { allocationLabel } from '../../utils/planning';

/** Drift within this many points reads as "on target". */
const ON_TARGET_POINTS = 0.5;

/**
 * A class keeps its slot from the dashboard's allocation (colour follows the entity); instruments are ranked bars of
 * one hue (the investments slot).
 */
const lineColor = (item: AllocationItem, level: AllocationLevel) =>
    level === 'ASSET_CLASS' && item.instrumentId == null ? allocationColor(item.key as AllocationKey) : SERIES_COLOR.investments;

export function DriftText({ item }: { item: AllocationItem }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    if (item.driftPct == null || item.targetPct == null) return <Text size="sm" c="dimmed">—</Text>;
    const direction = Math.abs(item.driftPct) < ON_TARGET_POINTS ? 'onTarget' : item.driftPct > 0 ? 'over' : 'under';
    const Icon = direction === 'onTarget' ? IconMinus : direction === 'over' ? IconArrowUpRight : IconArrowDownRight;
    return (
        <Group gap={4} wrap="nowrap" style={NUMERIC_CELL}>
            <Icon size={14} aria-hidden />
            <Text size="sm" fw={600}>
                {t('allocation.points', { value: fmt.signedNumber(item.driftPct) })}
            </Text>
            <Text size="sm" c="dimmed">
                {t(`allocation.${direction}`)}
            </Text>
        </Group>
    );
}

/**
 * Current weight vs target per line on one shared percent scale: the bar is the current weight, the tick the target.
 * No second axis: the drift in points and euros is printed beside each bar.
 */
export function AllocationBars({ items, level, compact = false }: { items: AllocationItem[]; level: AllocationLevel; compact?: boolean }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const scale = Math.max(1, ...items.flatMap(i => [i.currentPct ?? 0, i.targetPct ?? 0]));
    const at = (pct: number) => `${Math.max(0, Math.min(100, (pct / scale) * 100))}%`;

    return (
        <Stack gap="md" component="ul" m={0} p={0} style={{ listStyle: 'none' }}>
            {items.map(item => {
                const name = allocationLabel(item, t);
                const color = lineColor(item, level);
                const target = item.targetPct;
                const hasTarget = target != null;
                const tooltip = (
                    <Stack gap={0}>
                        <Text size="xs" fw={600}>
                            {name}
                        </Text>
                        <Text size="xs">
                            {t('allocation.current')}: {fmt.pct(item.currentPct)} · {fmt.money(item.value)}
                        </Text>
                        {hasTarget && (
                            <Text size="xs">
                                {t('allocation.target')}: {fmt.pct(item.targetPct)}
                            </Text>
                        )}
                        {item.driftPct != null && hasTarget && (
                            <Text size="xs">
                                {t('allocation.drift')}: {t('allocation.points', { value: fmt.signedNumber(item.driftPct) })} ·{' '}
                                {fmt.signedMoney(item.driftAmount)}
                            </Text>
                        )}
                    </Stack>
                );
                return (
                    <Box component="li" key={item.key}>
                        <Group justify="space-between" gap="xs" wrap="nowrap" mb={4}>
                            <Group gap={8} wrap="nowrap" miw={0}>
                                <SeriesKey color={color} />
                                <Text size="sm" fw={500} truncate>
                                    {name}
                                </Text>
                                {item.missingPrice && (
                                    <Badge size="xs" variant="light" color="yellow" style={{ flexShrink: 0 }}>
                                        {t('allocation.missingPrice')}
                                    </Badge>
                                )}
                            </Group>
                            <Group gap={6} wrap="nowrap" style={NUMERIC_CELL}>
                                <Text size="sm" fw={700}>
                                    {fmt.pct(item.currentPct)}
                                </Text>
                                {hasTarget && (
                                    <Text size="sm" c="dimmed">
                                        / {item.targetPct === 0 ? t('allocation.noTarget') : fmt.pct(item.targetPct)}
                                    </Text>
                                )}
                            </Group>
                        </Group>
                        <Tooltip label={tooltip} withArrow position="top-start" events={{ hover: true, focus: true, touch: true }}>
                            <Box
                                role="img"
                                tabIndex={0}
                                aria-label={t('allocation.barLabel', {
                                    name,
                                    current: fmt.pct(item.currentPct),
                                    target: hasTarget ? fmt.pct(item.targetPct) : '—',
                                })}
                                pos="relative"
                                py={6}
                                style={{ cursor: 'default' }}
                            >
                                <Box h={8} style={{ borderRadius: 4, background: 'var(--mantine-color-default-hover)' }}>
                                    <Box
                                        h={8}
                                        bg={color}
                                        style={{
                                            width: at(item.currentPct ?? 0),
                                            minWidth: (item.currentPct ?? 0) > 0 ? 4 : 0,
                                            borderRadius: 4,
                                        }}
                                    />
                                </Box>
                                {target != null && target > 0 && (
                                    <Box
                                        aria-hidden
                                        pos="absolute"
                                        top={2}
                                        w={3}
                                        h={16}
                                        style={{
                                            left: `calc(${at(target)} - 1.5px)`,
                                            background: 'var(--mantine-color-text)',
                                            borderRadius: 2,
                                            boxShadow: '0 0 0 2px var(--maney-card-bg)',
                                        }}
                                    />
                                )}
                            </Box>
                        </Tooltip>
                        {!compact && hasTarget && (
                            <Group justify="space-between" gap="xs" wrap="wrap" mt={2}>
                                <DriftText item={item} />
                                <Text size="sm" c="dimmed" style={NUMERIC_CELL}>
                                    {fmt.signedMoney(item.driftAmount)}
                                </Text>
                            </Group>
                        )}
                    </Box>
                );
            })}
        </Stack>
    );
}

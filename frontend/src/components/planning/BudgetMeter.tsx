import { Badge, Box, Group, Stack, Text, Tooltip } from '@mantine/core';
import { IconAlertOctagon, IconAlertTriangle, IconCircleCheck } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { NUMERIC_CELL } from '../charts/style';
import type { BudgetProgressItem, BudgetStatus } from '../../types/planning';
import { useFormat } from '../../utils/format';
import { budgetBar } from '../../utils/planning';

/** Status colours are reserved for state (never series colours) and always come with an icon and a label. */
const STATUS: Record<BudgetStatus, { color: string; icon: typeof IconCircleCheck }> = {
    OK: { color: 'teal', icon: IconCircleCheck },
    WARNING: { color: 'yellow', icon: IconAlertTriangle },
    OVER: { color: 'red', icon: IconAlertOctagon },
};

export function BudgetStatusBadge({ status }: { status: BudgetStatus }) {
    const { t } = useTranslation();
    const { color, icon: Icon } = STATUS[status];
    return (
        <Badge variant="light" color={color} size="sm" leftSection={<Icon size={12} />} style={{ flexShrink: 0 }}>
            {t(`budgets.status.${status}`)}
        </Badge>
    );
}

interface Props {
    item: BudgetProgressItem;
    /** Shows the month-end projection mark (current month only). */
    showProjected: boolean;
    currency: string;
    /** Fewer details (dashboard card): no rollover line. */
    compact?: boolean;
}

/**
 * One budget as a meter: the fill (status colour) is what was spent, on a track of the same hue. When the spending or
 * the projection goes past the budget, the scale extends and a line marks the limit; a tick marks the projection.
 * The figures next to it carry the numbers, so the bar has no text.
 */
export function BudgetMeter({ item, showProjected, currency, compact = false }: Props) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const name = item.categoryId == null ? t('budgets.total') : (item.name ?? '');
    const geometry = budgetBar(item, showProjected);
    const color = STATUS[item.status].color;
    const over = item.remaining < 0;

    return (
        <Stack gap={6}>
            <Group justify="space-between" gap="xs" wrap="nowrap">
                <Text fw={600} size="sm" truncate>
                    {item.emoji ? `${item.emoji} ${name}` : name}
                </Text>
                <BudgetStatusBadge status={item.status} />
            </Group>
            <Box
                role="img"
                aria-label={t('budgets.barLabel', {
                    name,
                    spent: fmt.money(item.spent, currency),
                    budget: fmt.money(item.budget, currency),
                    pct: fmt.fraction(item.pct, 0),
                })}
                pos="relative"
                h={10}
                style={{ borderRadius: 5, background: `var(--mantine-color-${color}-light)` }}
            >
                <Box
                    h={10}
                    style={{
                        width: `${geometry.spent}%`,
                        minWidth: geometry.spent > 0 ? 4 : 0,
                        borderRadius: 5,
                        background: `var(--mantine-color-${color}-filled)`,
                    }}
                />
                {geometry.limit !== null && (
                    <Box
                        aria-hidden
                        pos="absolute"
                        top={-3}
                        w={2}
                        h={16}
                        style={{ left: `calc(${geometry.limit}% - 1px)`, background: 'var(--mantine-color-text)', borderRadius: 1 }}
                    />
                )}
                {geometry.projected !== null && (
                    <Tooltip label={t('budgets.projected', { amount: fmt.money(item.projected, currency) })} withArrow>
                        {/* A wider invisible hit area around the 2 px tick. */}
                        <Box
                            pos="absolute"
                            top={-6}
                            w={14}
                            h={22}
                            style={{ left: `calc(${geometry.projected}% - 7px)`, display: 'flex', justifyContent: 'center' }}
                        >
                            <Box
                                w={2}
                                h={22}
                                style={{
                                    background: 'var(--mantine-color-dimmed)',
                                    borderRadius: 1,
                                    boxShadow: '0 0 0 1px var(--mantine-color-body)',
                                }}
                            />
                        </Box>
                    </Tooltip>
                )}
            </Box>
            <Group justify="space-between" gap="xs" wrap="wrap" style={NUMERIC_CELL}>
                <Text size="sm">
                    {t('budgets.spentOf', { spent: fmt.money(item.spent, currency), budget: fmt.money(item.budget, currency) })}
                </Text>
                <Text size="sm" c={over ? 'red' : 'dimmed'} fw={over ? 600 : 400}>
                    {over
                        ? t('budgets.over', { amount: fmt.money(-item.remaining, currency) })
                        : t('budgets.remaining', { amount: fmt.money(item.remaining, currency) })}
                </Text>
            </Group>
            {(showProjected || (!compact && item.carriedOver !== 0)) && (
                <Stack gap={0}>
                    {/* Kept in the compact card too: a WARNING can come from the projection alone. */}
                    {showProjected && (
                        <Text size="xs" c="dimmed">
                            {t('budgets.projected', { amount: fmt.money(item.projected, currency) })}
                        </Text>
                    )}
                    {!compact && item.carriedOver !== 0 && (
                        <Text size="xs" c="dimmed">
                            {item.carriedOver > 0
                                ? t('budgets.carried', { amount: fmt.money(item.carriedOver, currency) })
                                : t('budgets.carriedNegative', { amount: fmt.money(-item.carriedOver, currency) })}
                        </Text>
                    )}
                </Stack>
            )}
        </Stack>
    );
}

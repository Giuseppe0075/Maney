import { Box, Group, Stack, Text, UnstyledButton } from '@mantine/core';
import { useReducedMotion } from '@mantine/hooks';
import { useTranslation } from 'react-i18next';
import { NUMERIC_CELL, SERIES_COLOR } from '../charts/style';
import { CountUp } from '../CountUp';
import { useFormat } from '../../utils/format';
import type { CashFlowSide } from '../../utils/reports';
import { ASIDE_WIDTH } from './CategoryRing';

const BAR_HEIGHT = 140;
/** As the year's bars (CHART_MOTION): half a second, ease-in-out. */
const GLIDE = 'height 500ms cubic-bezier(0.65, 0, 0.35, 1), opacity 150ms';

/**
 * A month's income and expenses as two bars, beside the category ring. The bars glide to a new month's values; a bar
 * shows its side in the ring.
 */
export function MonthBars({
    income,
    expense,
    side,
    onSideChange,
}: {
    income: number;
    expense: number;
    side: CashFlowSide;
    onSideChange: (side: CashFlowSide) => void;
}) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const reduced = useReducedMotion();
    const max = Math.max(income, expense);
    const bars = [
        { key: 'income' as const, value: income, color: SERIES_COLOR.income, label: t('reports.income') },
        { key: 'expense' as const, value: expense, color: SERIES_COLOR.expense, label: t('reports.expense') },
    ];
    return (
        <Group gap={8} wrap="nowrap" align="flex-end" w={ASIDE_WIDTH} style={{ flex: 'none' }} role="group" aria-label={t('liquidity.month.bars')}>
            {bars.map(bar => {
                const active = side === bar.key;
                const height = max > 0 ? Math.max(2, (bar.value / max) * BAR_HEIGHT) : 2;
                return (
                    <UnstyledButton
                        key={bar.key}
                        onClick={() => onSideChange(bar.key)}
                        aria-pressed={active}
                        aria-label={`${bar.label}: ${fmt.money(bar.value)}`}
                        style={{ flex: 1, minWidth: 0 }}
                    >
                        <Stack gap={4} align="center">
                            <Text size="xs" fw={600} style={{ ...NUMERIC_CELL, whiteSpace: 'nowrap' }}>
                                <CountUp value={bar.value} format={fmt.compactMoney} />
                            </Text>
                            <Box h={BAR_HEIGHT} w="100%" style={{ display: 'flex', alignItems: 'flex-end' }}>
                                <Box
                                    w="100%"
                                    bg={bar.color}
                                    style={{
                                        height,
                                        borderRadius: '4px 4px 0 0',
                                        opacity: active ? 1 : 0.35,
                                        transition: reduced ? undefined : GLIDE,
                                    }}
                                />
                            </Box>
                            <Text size="xs" c={active ? undefined : 'dimmed'} fw={active ? 600 : 400}>
                                {bar.label}
                            </Text>
                        </Stack>
                    </UnstyledButton>
                );
            })}
        </Group>
    );
}

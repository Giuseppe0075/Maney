import type { ReactNode } from 'react';
import { Group, Paper, SimpleGrid, Stack, Text, Tooltip, UnstyledButton } from '@mantine/core';
import { IconInfoCircle } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import type { PerformancePeriod, PeriodKey } from '../types/reports';
import { gainColor, useFormat } from '../utils/format';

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

/** The dashboard's performance: the return % (always with the gain's sign) and the gain in € for a few periods. */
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

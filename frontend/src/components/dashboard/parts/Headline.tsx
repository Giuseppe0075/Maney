import type { ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { ActionIcon, Alert, Anchor, Group, Loader, Text } from '@mantine/core';
import { IconAlertTriangle, IconRefresh } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import type { Polled } from '../../../hooks/usePolledLoad';
import type { NetWorth } from '../../../types/reports';
import { gainColor, useFormat } from '../../../utils/format';
import { SERIES_COLOR } from '../../charts/style';
import { PATHS } from '../../layout/nav';
import { CountUp } from '../../CountUp';
import { SectionCard } from '../../SectionCard';
import { ErrorAlert, LoadingState } from '../../states';

/**
 * What a widget fed by a polled source shows: the figures once they arrived, with the error of a failed refresh above
 * them; before that a spinner or the error.
 */
export function PolledBody<T>({
    source,
    compact,
    children,
}: {
    source: Polled<T>;
    /** A small spinner, for tiles. */
    compact?: boolean;
    children: (data: T) => ReactNode;
}) {
    const { t } = useTranslation();
    const loading = compact ? <Loader size="xs" mt="xs" aria-label={t('common.loading')} /> : <LoadingState />;
    // A tile has room for one line: the message, cut short (whole on hover), and a retry button.
    const error =
        source.error &&
        (compact ? (
            <Group gap={4} wrap="nowrap" mt={4} role="alert">
                <Text size="xs" c="red" truncate title={source.error}>
                    {source.error}
                </Text>
                <ActionIcon size="sm" variant="subtle" color="red" onClick={source.reload} aria-label={t('common.retry')}>
                    <IconRefresh size={14} />
                </ActionIcon>
            </Group>
        ) : (
            <ErrorAlert message={source.error} onRetry={source.reload} />
        ));
    return (
        <>
            {error}
            {source.data ? children(source.data) : !source.error && loading}
        </>
    );
}

/** Total net worth, net of tax, the quotes' age and, when some positions have no price, a warning. */
export function NetWorthCard({ netWorth }: { netWorth: Polled<NetWorth> }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    return (
        <SectionCard title={t('dashboard.total')} variant="headline">
            <PolledBody source={netWorth}>
                {data => (
                    <>
                        <Text fz={{ base: 36, sm: 48 }} fw={700} lh={1.15}>
                            <CountUp value={data.total} format={fmt.money} />
                        </Text>
                        <Text size="sm" c="dimmed" mt={4}>
                            {t('dashboard.netOfTax', {
                                amount: fmt.money(data.totalNetOfTax),
                                tax: fmt.money(data.investments.estimatedTax),
                            })}
                        </Text>
                        <Text size="xs" c="dimmed" mt="xs">
                            {data.lastQuoteAt
                                ? t('investments.quotesUpdated', { age: fmt.age(data.lastQuoteAt, netWorth.now) })
                                : t('investments.noQuotes')}
                            {data.refreshing && ` · ${t('investments.refreshing')}`} · {t('investments.delayNote')}
                        </Text>
                        {data.investments.missingPrices > 0 && (
                            <Alert color="yellow" variant="light" icon={<IconAlertTriangle size={18} />} mt="sm">
                                {t('dashboard.missingPrices', { count: data.investments.missingPrices })}
                            </Alert>
                        )}
                    </>
                )}
            </PolledBody>
        </SectionCard>
    );
}

function FigureTile({
    title,
    marker,
    netWorth,
    figure,
    sub,
}: {
    title: string;
    marker?: string;
    netWorth: Polled<NetWorth>;
    figure: (data: NetWorth) => number;
    sub?: (data: NetWorth) => ReactNode;
}) {
    const fmt = useFormat();
    return (
        <SectionCard title={title} variant="tile" marker={marker}>
            <PolledBody source={netWorth} compact>
                {data => (
                    <>
                        <Text fw={700} fz="lg" mt={4}>
                            <CountUp value={figure(data)} format={fmt.money} />
                        </Text>
                        {sub && (
                            <Text size="xs" c="dimmed" mt={2}>
                                {sub(data)}
                            </Text>
                        )}
                    </>
                )}
            </PolledBody>
        </SectionCard>
    );
}

export function LiquidityTile({ netWorth }: { netWorth: Polled<NetWorth> }) {
    const { t } = useTranslation();
    return (
        <FigureTile
            title={t('dashboard.liquidity')}
            marker={SERIES_COLOR.liquidity}
            netWorth={netWorth}
            figure={data => data.liquidity.total}
        />
    );
}

export function InvestmentsTile({ netWorth }: { netWorth: Polled<NetWorth> }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    return (
        <FigureTile
            title={t('dashboard.investments')}
            marker={SERIES_COLOR.investments}
            netWorth={netWorth}
            figure={data => data.investments.marketValue}
            sub={data => (
                <Text span inherit c={gainColor(data.investments.unrealizedGain)}>
                    {data.investments.costBasis > 0
                        ? t('dashboard.unrealizedPct', {
                              pct: fmt.signedPct((data.investments.unrealizedGain / data.investments.costBasis) * 100),
                              amount: fmt.signedMoney(data.investments.unrealizedGain),
                          })
                        : t('dashboard.unrealized', { amount: fmt.signedMoney(data.investments.unrealizedGain) })}
                </Text>
            )}
        />
    );
}

export function OtherAssetsTile({ netWorth }: { netWorth: Polled<NetWorth> }) {
    const { t } = useTranslation();
    return (
        <FigureTile
            title={t('dashboard.otherAssets')}
            netWorth={netWorth}
            figure={data => data.otherAssets.total}
            sub={() => (
                <Anchor component={Link} to={PATHS.assets} size="xs">
                    {t('dashboard.otherAssetsLink')}
                </Anchor>
            )}
        />
    );
}

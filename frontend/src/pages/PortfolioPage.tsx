import { Link } from 'react-router-dom';
import { Button, Card, Group, SimpleGrid, Stack, Text, UnstyledButton } from '@mantine/core';
import { IconBuildingBank, IconPlus } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { portfolioApi } from '../api/portfolio';
import { PATHS } from '../components/layout/nav';
import { Empty, ErrorAlert, LoadingState, PageHeader } from '../components/states';
import { useLoad } from '../hooks/useLoad';
import { useFormat } from '../utils/format';
import { CountUp } from '../components/CountUp';

const loadPortfolio = () => portfolioApi.get();

/** Other assets (house, car, ...): estimated values the user keeps up to date by hand. */
export function PortfolioPage() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { data: portfolio, error, loading, reload } = useLoad(loadPortfolio);
    const assets = portfolio?.illiquidAssets ?? [];
    const totals = new Map<string, number>();
    for (const asset of assets) totals.set(asset.currency, (totals.get(asset.currency) ?? 0) + asset.estimatedValue);

    return (
        <>
            <PageHeader title={t('assets.title')}>
                <Button leftSection={<IconPlus size={18} />} component={Link} to={`${PATHS.assets}/new`}>
                    {t('assets.add')}
                </Button>
            </PageHeader>
            <Text size="sm" c="dimmed" mb="md">
                {t('assets.intro')}
            </Text>

            {error && <ErrorAlert message={error} onRetry={reload} />}
            {loading && !portfolio && !error && <LoadingState />}
            {portfolio && assets.length === 0 && (
                <Empty title={t('assets.empty')} description={t('assets.emptyHint')} icon={<IconBuildingBank size={32} stroke={1.5} />}>
                    <Button leftSection={<IconPlus size={16} />} component={Link} to={`${PATHS.assets}/new`}>
                        {t('assets.add')}
                    </Button>
                </Empty>
            )}
            {assets.length > 0 && (
                <Stack gap="md">
                    <Card withBorder>
                        <Text size="sm" c="dimmed">
                            {t('assets.total')}
                        </Text>
                        {[...totals.entries()].map(([currency, total]) => (
                            <Text key={currency} fz={28} fw={700}>
                                <CountUp value={total} format={value => fmt.money(value, currency)} />
                            </Text>
                        ))}
                    </Card>
                    <SimpleGrid cols={{ base: 1, sm: 2, lg: 3 }} spacing="sm">
                        {assets.map(asset => (
                            <UnstyledButton
                                key={asset.id}
                                component={Link}
                                to={`${PATHS.assets}/${asset.id}`}
                                aria-label={t('assets.open', { name: asset.name })}
                            >
                                <Card withBorder h="100%">
                                    <Group justify="space-between" align="flex-start" wrap="nowrap">
                                        <Stack gap={2} miw={0}>
                                            <Text fw={600} truncate>
                                                {asset.name}
                                            </Text>
                                            {asset.description && (
                                                <Text size="sm" c="dimmed" lineClamp={2}>
                                                    {asset.description}
                                                </Text>
                                            )}
                                        </Stack>
                                        <Text fw={700} style={{ whiteSpace: 'nowrap' }}>
                                            {fmt.money(asset.estimatedValue, asset.currency)}
                                        </Text>
                                    </Group>
                                </Card>
                            </UnstyledButton>
                        ))}
                    </SimpleGrid>
                </Stack>
            )}
        </>
    );
}

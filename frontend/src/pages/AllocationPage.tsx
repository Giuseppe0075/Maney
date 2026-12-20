import { useCallback, useMemo, useState, type FormEvent } from 'react';
import {
    ActionIcon,
    Alert,
    Box,
    Button,
    Card,
    Divider,
    Group,
    Modal,
    Paper,
    SegmentedControl,
    Select,
    SimpleGrid,
    Stack,
    Table,
    Text,
    TextInput,
    Title,
} from '@mantine/core';
import { useMediaQuery } from '@mantine/hooks';
import { notifications } from '@mantine/notifications';
import { IconAlertTriangle, IconChartPie, IconCircleCheck, IconPlus, IconTarget, IconX } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { allocationApi } from '../api/allocation';
import { errorCode } from '../api/client';
import { instrumentsApi } from '../api/instruments';
import { NUMERIC_CELL } from '../components/charts/style';
import { AllocationBars } from '../components/planning/AllocationBars';
import { SectionTabs } from '../components/layout/SectionTabs';
import { Empty, ErrorAlert, LoadingState, PageHeader } from '../components/states';
import { useData } from '../context/data';
import { useFormError } from '../hooks/useApiError';
import { useLoad } from '../hooks/useLoad';
import { usePolledLoad } from '../hooks/usePolledLoad';
import type { ErrorCode } from '../types/errors';
import {
    ASSET_CLASS_KEYS,
    type Allocation,
    type AllocationLevel,
    type AllocationTargets,
} from '../types/planning';
import { MONEY_DECIMALS, parseDecimal, useFormat } from '../utils/format';
import { allocationLabel, targetsBlocker, validateTargets, type TargetRow, type TargetRowError } from '../utils/planning';
import { CountUp } from '../components/CountUp';

/**
 * Target allocation of the invested part: current vs target per line, drift, how to split the next contribution and
 * an informational rebalancing. Reloads every 60 s while visible, like the other pages with quotes.
 */
export function AllocationPage() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { version } = useData();
    const isMobile = useMediaQuery('(max-width: 48em)');
    const [amountText, setAmountText] = useState('');
    const [amountError, setAmountError] = useState<string | null>(null);
    const [amount, setAmount] = useState<number | null>(null);
    const [editorOpen, setEditorOpen] = useState(false);

    const loader = useCallback(() => {
        void version;
        return allocationApi.get(amount);
    }, [amount, version]);
    const allocation = usePolledLoad(loader);
    const targets = useLoad(allocationApi.targets);

    const calculate = (event: FormEvent) => {
        event.preventDefault();
        const parsed = parseDecimal(amountText, fmt.locale, MONEY_DECIMALS);
        if (parsed.error === 'tooManyDecimals') return setAmountError(t('errors.tooManyDecimals', { count: MONEY_DECIMALS }));
        if (parsed.value == null || parsed.value <= 0) return setAmountError(t('allocation.contribution.invalid'));
        setAmountError(null);
        setAmount(parsed.value);
    };

    const data = allocation.data;
    const hasTargets = (targets.data?.targets.length ?? 0) > 0;
    const advice = data != null && data.missingPrices === 0 && hasTargets;

    return (
        <>
            <PageHeader title={t('investments.title')}>
                <Button leftSection={<IconTarget size={18} />} onClick={() => setEditorOpen(true)} disabled={!targets.data}>
                    {hasTargets ? t('allocation.editTargets') : t('allocation.setTargets')}
                </Button>
            </PageHeader>
            <SectionTabs section="investments" />

            {allocation.error && <ErrorAlert message={allocation.error} onRetry={allocation.reload} />}
            {targets.error && <ErrorAlert message={targets.error} onRetry={targets.reload} />}
            {!data && !allocation.error && <LoadingState />}
            {data && (
                <Stack gap="md">
                    <Summary data={data} />
                    {data.missingPrices > 0 && (
                        <Alert color="yellow" variant="light" icon={<IconAlertTriangle size={18} />}>
                            {t('allocation.missingPrices', { count: data.missingPrices })}
                        </Alert>
                    )}

                    <Card withBorder component="section" aria-labelledby="current-target-title">
                        <Title order={2} size="h4" id="current-target-title" mb="sm">
                            {t('allocation.currentVsTarget')}
                        </Title>
                        {targets.data && !hasTargets && (
                            <Empty
                                title={t('allocation.noTargets')}
                                description={t('allocation.noTargetsHint')}
                                icon={<IconChartPie size={32} stroke={1.5} />}
                            >
                                <Button leftSection={<IconTarget size={16} />} onClick={() => setEditorOpen(true)}>
                                    {t('allocation.setTargets')}
                                </Button>
                            </Empty>
                        )}
                        {data.items.length === 0 ? (
                            <Text size="sm" c="dimmed">
                                {t('allocation.nothingHeld')}
                            </Text>
                        ) : (
                            <Stack gap="sm">
                                <AllocationBars items={data.items} level={data.level} />
                                {hasTargets && (
                                    <Text size="xs" c="dimmed">
                                        {t('allocation.legend')}
                                        {data.items.some(i => i.targetPct === 0) && ` · ${t('allocation.heldWithoutTarget')}`}
                                    </Text>
                                )}
                            </Stack>
                        )}
                    </Card>

                    {advice && (
                        <SimpleGrid cols={{ base: 1, md: 2 }} spacing="md">
                            <Card withBorder component="section" aria-labelledby="contribution-title">
                                <Title order={2} size="h4" id="contribution-title" mb={4}>
                                    {t('allocation.contribution.title')}
                                </Title>
                                <Text size="sm" c="dimmed" mb="sm">
                                    {t('allocation.contribution.hint')}
                                </Text>
                                <form onSubmit={calculate} noValidate>
                                    <Group align="flex-start" gap="xs" wrap="nowrap">
                                        <TextInput
                                            flex={1}
                                            aria-label={t('allocation.contribution.amount')}
                                            placeholder={t('allocation.contribution.amount')}
                                            inputMode="decimal"
                                            autoComplete="off"
                                            value={amountText}
                                            onChange={e => setAmountText(e.currentTarget.value)}
                                            error={amountError}
                                            rightSection={<Text c="dimmed" size="sm">EUR</Text>}
                                            rightSectionWidth={52}
                                        />
                                        <Button type="submit">{t('allocation.contribution.calculate')}</Button>
                                    </Group>
                                </form>
                                {data.contributionAmount != null && <Contribution data={data} />}
                            </Card>
                            <Rebalancing data={data} />
                        </SimpleGrid>
                    )}
                </Stack>
            )}

            <Modal
                opened={editorOpen}
                onClose={() => setEditorOpen(false)}
                title={t('allocation.editor.title')}
                size="lg"
                fullScreen={isMobile}
                radius={isMobile ? 0 : 'md'}
            >
                {editorOpen && targets.data && (
                    <TargetsEditor
                        targets={targets.data}
                        onCancel={() => setEditorOpen(false)}
                        onSaved={() => {
                            setEditorOpen(false);
                            targets.reload();
                            allocation.reload();
                        }}
                    />
                )}
            </Modal>
        </>
    );
}

function Summary({ data }: { data: Allocation }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { liquidity } = data;
    return (
        <SimpleGrid cols={{ base: 1, xs: 2 }} spacing="sm">
            <Paper withBorder p="sm" radius="md">
                <Text size="xs" c="dimmed" fw={600} tt="uppercase">
                    {t('allocation.invested')}
                </Text>
                <Text fw={700} fz="lg" mt={4}>
                    <CountUp value={data.invested} format={value => fmt.money(value, data.currency)} />
                </Text>
                {data.refreshing && (
                    <Text size="xs" c="dimmed" mt={2}>
                        {t('allocation.refreshing')}
                    </Text>
                )}
            </Paper>
            <Paper withBorder p="sm" radius="md">
                <Text size="xs" c="dimmed" fw={600} tt="uppercase">
                    {t('allocation.liquidity')}
                </Text>
                <Text fw={700} fz="lg" mt={4}>
                    <CountUp value={liquidity.current} format={value => fmt.money(value, data.currency)} />
                </Text>
                {liquidity.target != null && (
                    <Text size="xs" c="dimmed" mt={2}>
                        {t('allocation.liquidityTarget', { amount: fmt.money(liquidity.target, data.currency) })}
                        {liquidity.available != null &&
                            ` · ${t('allocation.liquidityAvailable', {
                                // No-break joiner: keeps the sign attached to the amount when the line wraps.
                                amount: fmt.signedMoney(liquidity.available, data.currency).replace(/^([+−-])/, '$1⁠'),
                            })}`}
                    </Text>
                )}
            </Paper>
        </SimpleGrid>
    );
}

function Contribution({ data }: { data: Allocation }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const lines = data.items.filter(i => (i.contribution ?? 0) > 0);
    return (
        <Table mt="sm" verticalSpacing={6} withRowBorders={false}>
            <Table.Tbody>
                {lines.map(item => (
                    <Table.Tr key={item.key}>
                        <Table.Td px={0}>
                            <Text size="sm">{allocationLabel(item, t)}</Text>
                        </Table.Td>
                        <Table.Td ta="right" style={NUMERIC_CELL}>
                            <Text size="sm" fw={600}>
                                {fmt.money(item.contribution, data.currency)}
                            </Text>
                        </Table.Td>
                        <Table.Td ta="right" px={0} style={NUMERIC_CELL}>
                            <Text size="xs" c="dimmed">
                                {t('allocation.contribution.after', { pct: fmt.pct(item.afterPct) })}
                            </Text>
                        </Table.Td>
                    </Table.Tr>
                ))}
                <Table.Tr style={{ borderTop: '1px solid var(--mantine-color-default-border)' }}>
                    <Table.Td px={0}>
                        <Text size="sm" fw={600}>
                            {t('allocation.contribution.total')}
                        </Text>
                    </Table.Td>
                    <Table.Td ta="right" style={NUMERIC_CELL}>
                        <Text size="sm" fw={700}>
                            {fmt.money(data.contributionAmount, data.currency)}
                        </Text>
                    </Table.Td>
                    <Table.Td />
                </Table.Tr>
            </Table.Tbody>
        </Table>
    );
}

function Rebalancing({ data }: { data: Allocation }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const totals = data.rebalancing;
    if (!totals) return null;
    const lines = data.items.filter(i => i.rebalanceAmount != null && Math.abs(i.rebalanceAmount) >= 0.01);
    return (
        <Card withBorder component="section" aria-labelledby="rebalancing-title">
            <Title order={2} size="h4" id="rebalancing-title" mb={4}>
                {t('allocation.rebalancing.title')}
            </Title>
            <Text size="sm" c="dimmed" mb="sm">
                {t('allocation.rebalancing.hint')}
            </Text>
            {lines.length === 0 ? (
                <Text size="sm">{t('allocation.rebalancing.none')}</Text>
            ) : (
                <Stack gap="xs">
                    {lines.map(item => {
                        const buy = (item.rebalanceAmount ?? 0) > 0;
                        return (
                            <Group key={item.key} justify="space-between" gap="xs" wrap="nowrap">
                                <Text size="sm" truncate>
                                    {allocationLabel(item, t)}
                                </Text>
                                <Box ta="right" style={NUMERIC_CELL}>
                                    <Text size="sm" fw={600}>
                                        {buy ? t('allocation.rebalancing.buy') : t('allocation.rebalancing.sell')}{' '}
                                        {fmt.money(Math.abs(item.rebalanceAmount ?? 0), data.currency)}
                                    </Text>
                                    {(item.rebalanceTax ?? 0) > 0 && (
                                        <Text size="xs" c="dimmed">
                                            {t('allocation.rebalancing.tax', { amount: fmt.money(item.rebalanceTax, data.currency) })}
                                        </Text>
                                    )}
                                </Box>
                            </Group>
                        );
                    })}
                    <Divider />
                    <SimpleGrid cols={3} spacing="xs">
                        {(
                            [
                                ['buys', totals.buys],
                                ['sells', totals.sells],
                                ['estimatedTax', totals.estimatedTax],
                            ] as const
                        ).map(([key, value]) => (
                            <Box key={key}>
                                <Text size="xs" c="dimmed">
                                    {t(`allocation.rebalancing.${key}`)}
                                </Text>
                                <Text size="sm" fw={600} style={NUMERIC_CELL}>
                                    {fmt.money(value, data.currency)}
                                </Text>
                            </Box>
                        ))}
                    </SimpleGrid>
                </Stack>
            )}
        </Card>
    );
}

const emptyRow = (): TargetRow => ({ key: null, pct: '' });

/** API errors about the list of targets as a whole, shown under it. */
const TARGETS_LIST_CODES: ReadonlySet<ErrorCode> = new Set([
    'TARGETS_SUM',
    'TARGETS_MIXED_LEVELS',
    'TARGETS_UNKNOWN_KEY',
    'TARGETS_DUPLICATE',
    'UNKNOWN_INSTRUMENT',
]);

/**
 * Replaces the whole set of targets (one level: classes or instruments), with a live sum that must reach 100, and the
 * cash to keep. Removing every line and saving clears the targets.
 */
function TargetsEditor({ targets, onSaved, onCancel }: { targets: AllocationTargets; onSaved: () => void; onCancel: () => void }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const toFormError = useFormError();
    const instruments = useLoad(instrumentsApi.list);
    const [level, setLevel] = useState<AllocationLevel>(targets.level ?? 'ASSET_CLASS');
    const [rows, setRows] = useState<TargetRow[]>(() =>
        targets.targets.length > 0 ? targets.targets.map(tg => ({ key: tg.key, pct: fmt.toInput(tg.targetPct) })) : [emptyRow()],
    );
    const [liquidity, setLiquidity] = useState(() => fmt.toInput(targets.liquidityTarget));
    const [liquidityError, setLiquidityError] = useState<string | null>(null);
    const [formError, setFormError] = useState<string | null>(null);
    const [targetsError, setTargetsError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);

    const options = useMemo(() => {
        if (level === 'ASSET_CLASS') return ASSET_CLASS_KEYS.map(key => ({ value: key, label: t(`assetClasses.${key}`) }));
        const list = (instruments.data ?? []).map(i => ({ value: `instrument:${i.id}`, label: `${i.name} (${i.isin})` }));
        // Targets on instruments deleted from the catalog stay until replaced.
        for (const target of targets.targets) {
            if (target.instrumentId != null && !list.some(o => o.value === target.key)) {
                list.push({ value: target.key, label: target.name ?? t('allocation.unknownInstrument') });
            }
        }
        return list;
    }, [level, instruments.data, targets.targets, t]);

    const validation = validateTargets(rows, fmt.locale);
    const blocker = targetsBlocker(validation, rows.length, targets.targets.length > 0);
    const setRow = (index: number, change: Partial<TargetRow>) => {
        setTargetsError(null);
        setRows(previous => previous.map((row, i) => (i === index ? { ...row, ...change } : row)));
    };
    const changeLevel = (next: AllocationLevel) => {
        setLevel(next);
        setRows([emptyRow()]);
        setTargetsError(null);
    };

    const errorText = (error: TargetRowError | null) => (error ? t(`allocation.editor.errors.${error}`) : undefined);

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        if (busy) return;
        setFormError(null);
        const parsedLiquidity = parseDecimal(liquidity, fmt.locale, MONEY_DECIMALS);
        if (parsedLiquidity.error || (parsedLiquidity.value != null && parsedLiquidity.value < 0)) {
            setLiquidityError(
                parsedLiquidity.error === 'tooManyDecimals'
                    ? t('errors.tooManyDecimals', { count: MONEY_DECIMALS })
                    : t('allocation.editor.errors.liquidity'),
            );
            return;
        }
        setLiquidityError(null);
        if (blocker || !validation.targets) return;
        setBusy(true);
        try {
            await allocationApi.replaceTargets({ targets: validation.targets, liquidityTarget: parsedLiquidity.value });
            notifications.show({
                message: validation.targets.length > 0 ? t('allocation.editor.saved') : t('allocation.editor.cleared'),
                color: 'teal',
            });
            onSaved();
        } catch (err) {
            const result = toFormError(err);
            if (!result) return;
            // Problems with the list itself go under the list; the cash amount's under its field.
            const code = errorCode(err);
            const fields = Object.keys(result.fieldErrors);
            if ((code != null && TARGETS_LIST_CODES.has(code)) || fields.some(f => f.startsWith('targets'))) {
                setTargetsError(fields.length > 0 ? Object.values(result.fieldErrors).join(' ') : result.message);
            } else if (result.fieldErrors.liquidityTarget) {
                setLiquidityError(result.fieldErrors.liquidityTarget);
            } else {
                setFormError(result.message);
            }
        } finally {
            setBusy(false);
        }
    };

    const used = new Set(rows.map(r => r.key).filter(Boolean));
    const sumText = t('allocation.editor.sum', { sum: fmt.pct(validation.sum) });
    const sumStatus = validation.sumOk
        ? null
        : validation.missing > 0
          ? t('allocation.editor.missing', { points: fmt.number(validation.missing, 2) })
          : t('allocation.editor.excess', { points: fmt.number(-validation.missing, 2) });
    const editing = rows.some(r => r.key != null || r.pct.trim() !== '');

    return (
        <form onSubmit={submit} noValidate>
            <Stack gap="md">
                <Stack gap={4}>
                    <SegmentedControl
                        fullWidth
                        value={level}
                        onChange={value => changeLevel(value as AllocationLevel)}
                        aria-label={t('allocation.editor.level')}
                        data={(['ASSET_CLASS', 'INSTRUMENT'] as const).map(value => ({
                            value,
                            label: t(`allocation.editor.levels.${value}`),
                        }))}
                    />
                    <Text size="xs" c="dimmed">
                        {t('allocation.editor.levelHint')}
                    </Text>
                </Stack>

                <Stack gap="xs">
                    {rows.map((row, index) => (
                        <Group key={index} gap="xs" align="flex-start" wrap="nowrap">
                            <Select
                                flex={1}
                                miw={0}
                                aria-label={`${t('allocation.editor.key')} ${index + 1}`}
                                placeholder={t('allocation.editor.key')}
                                data={options.map(o => ({ ...o, disabled: o.value !== row.key && used.has(o.value) }))}
                                value={row.key}
                                onChange={value => setRow(index, { key: value })}
                                searchable={level === 'INSTRUMENT'}
                                nothingFoundMessage={instruments.loading ? t('common.loading') : undefined}
                                error={
                                    validation.rowErrors[index] === 'key' || validation.rowErrors[index] === 'duplicate'
                                        ? errorText(validation.rowErrors[index])
                                        : undefined
                                }
                                comboboxProps={{ withinPortal: true }}
                            />
                            <TextInput
                                w={110}
                                aria-label={`${t('allocation.editor.pct')} ${index + 1}`}
                                placeholder="0"
                                inputMode="decimal"
                                autoComplete="off"
                                value={row.pct}
                                onChange={e => setRow(index, { pct: e.currentTarget.value })}
                                rightSection={<Text size="sm" c="dimmed">%</Text>}
                                error={
                                    // Not on a row still blank, but as soon as it has a key or a typed value.
                                    (row.pct.trim() !== '' || row.key != null) &&
                                    validation.rowErrors[index] !== 'key' &&
                                    validation.rowErrors[index] !== 'duplicate'
                                        ? errorText(validation.rowErrors[index])
                                        : undefined
                                }
                            />
                            <ActionIcon
                                variant="subtle"
                                color="gray"
                                size="lg"
                                mt={2}
                                aria-label={`${t('allocation.editor.removeRow')} ${index + 1}`}
                                onClick={() => setRows(previous => previous.filter((_, i) => i !== index))}
                            >
                                <IconX size={16} />
                            </ActionIcon>
                        </Group>
                    ))}
                    <Group justify="space-between" gap="xs">
                        <Button
                            variant="subtle"
                            size="compact-sm"
                            leftSection={<IconPlus size={14} />}
                            onClick={() => setRows(previous => [...previous, emptyRow()])}
                            disabled={rows.length >= options.length}
                        >
                            {t('allocation.editor.addRow')}
                        </Button>
                        {rows.length > 0 && (
                            <Button variant="subtle" size="compact-sm" color="red" onClick={() => setRows([])}>
                                {t('allocation.editor.clear')}
                            </Button>
                        )}
                    </Group>
                    {targetsError && (
                        <Text size="sm" c="red" role="alert">
                            {targetsError}
                        </Text>
                    )}
                </Stack>

                {editing && (
                    <Group gap={6} wrap="nowrap" aria-live="polite" c={validation.sumOk ? 'teal' : 'orange'}>
                        {validation.sumOk ? <IconCircleCheck size={18} aria-hidden /> : <IconAlertTriangle size={18} aria-hidden />}
                        <Text size="sm" fw={600} c="var(--mantine-color-text)">
                            {sumText}
                        </Text>
                        {sumStatus && (
                            <Text size="sm" c="dimmed">
                                · {sumStatus}
                            </Text>
                        )}
                    </Group>
                )}

                <TextInput
                    label={t('allocation.editor.liquidityTarget')}
                    description={t('allocation.editor.liquidityHint')}
                    inputMode="decimal"
                    autoComplete="off"
                    value={liquidity}
                    onChange={e => setLiquidity(e.currentTarget.value)}
                    error={liquidityError}
                    rightSection={<Text c="dimmed" size="sm">EUR</Text>}
                    rightSectionWidth={52}
                />

                {formError && (
                    <Alert color="red" variant="light">
                        {formError}
                    </Alert>
                )}
                <Group justify="flex-end" gap="sm">
                    <Button variant="default" onClick={onCancel} disabled={busy}>
                        {t('common.cancel')}
                    </Button>
                    <Button type="submit" loading={busy} disabled={blocker != null} aria-describedby={blocker ? 'targets-blocker' : undefined}>
                        {t('common.save')}
                    </Button>
                </Group>
                {blocker && (
                    <Text id="targets-blocker" size="xs" c="dimmed" ta="right" mt={-8}>
                        {t(`allocation.editor.blocked.${blocker}`)}
                    </Text>
                )}
            </Stack>
        </form>
    );
}

import { useCallback, useRef, useState } from 'react';
import {
    ActionIcon,
    Badge,
    Button,
    Group,
    Indicator,
    type IndicatorProps,
    Modal,
    Stack,
    Table,
    Text,
    Tooltip,
    VisuallyHidden,
} from '@mantine/core';
import { modals } from '@mantine/modals';
import { notifications } from '@mantine/notifications';
import { IconChartLine, IconExclamationMark, IconPencil, IconPlus, IconTrash, IconWorld } from '@tabler/icons-react';
import { useMediaQuery } from '@mantine/hooks';
import { useTranslation } from 'react-i18next';
import { instrumentsApi } from '../api/instruments';
import { ExposureDetails } from '../components/analysis/ExposureDetails';
import { AddInstrumentForm, InstrumentTaxForm } from '../components/InstrumentForms';
import { Empty, ErrorAlert, LoadingState, PageHeader } from '../components/states';
import { useApiError } from '../hooks/useApiError';
import { QUOTE_REFRESH_MS, useVisiblePolling } from '../hooks/useVisiblePolling';
import type { Instrument } from '../types/investments';
import { exposureSourceStatus, type ExposureSourceStatus } from '../utils/exposureSource';
import { DASH, useFormat } from '../utils/format';
import { taxRatePercent } from '../utils/instruments';
import { priceSource } from '../utils/priceSource';

/** The mark on the "Esposizione" action: a dot when read from a fund page, an exclamation mark when that fails. */
const EXPOSURE_INDICATOR: Record<ExposureSourceStatus, IndicatorProps> = {
    none: { disabled: true },
    linked: { color: 'teal', size: 8, offset: 6 },
    failing: { color: 'orange', size: 14, offset: 6, label: <IconExclamationMark size={10} stroke={3} aria-hidden /> },
};

/** What a modal of the page is doing: adding an instrument, or editing the tax settings of one. */
type Editing = { kind: 'add' } | { kind: 'tax'; instrument: Instrument };

/**
 * The user's instruments with their latest quotes. Instruments are shared and server-managed: the user adds one by
 * ISIN, sets their own tax rate and treatment, views the breakdowns and removes it from their list.
 */
export function InstrumentsPage() {
    const { t } = useTranslation();
    const sourceLabel = (source: string) => {
        const label = priceSource(source);
        if (label.key === 'google') return t('instruments.sources.google', { exchange: label.values.exchange });
        return label.key ? t(`instruments.sources.${label.key}`) : label.raw;
    };
    const fmt = useFormat();
    const [instruments, setInstruments] = useState<Instrument[] | null>(null);
    const [editing, setEditing] = useState<Editing | null>(null);
    /** The instrument whose country and sector weights are shown. */
    const [exposureOf, setExposureOf] = useState<Instrument | null>(null);
    const isMobile = useMediaQuery('(max-width: 48em)');
    /** The instrument being removed; the other actions wait meanwhile. */
    const [removing, setRemoving] = useState<number | null>(null);
    /** Failure of the periodic list reload; action failures are shown as notifications. */
    const [listError, setListError] = useState<string | null>(null);
    const [now, setNow] = useState(() => Date.now());
    const requestSeq = useRef(0);
    const onApiError = useApiError();

    // Reloading the list is also what makes the backend refresh stale quotes, and shows pending instruments once ready.
    const loadInstruments = useCallback(async () => {
        const seq = ++requestSeq.current;
        try {
            const list = await instrumentsApi.list();
            if (seq !== requestSeq.current) return; // a newer request is in flight
            setInstruments(list);
            setListError(null);
        } catch (err) {
            const message = onApiError(err);
            if (seq === requestSeq.current && message) setListError(message);
        } finally {
            if (seq === requestSeq.current) setNow(Date.now());
        }
    }, [onApiError]);

    useVisiblePolling(loadInstruments, QUOTE_REFRESH_MS);

    /** Drops the answer of a list reload already in flight: it may predate this change. */
    const discardPendingLoad = () => {
        requestSeq.current++;
    };

    const replace = (updated: Instrument) => {
        discardPendingLoad();
        setInstruments(list => [...(list ?? []).filter(i => i.id !== updated.id), updated]);
    };

    const onAdded = (added: Instrument) => {
        replace(added);
        setEditing(null);
        notifications.show({ message: t('instruments.added', { name: added.name || added.isin }), color: 'teal' });
    };

    const onSaved = (saved: Instrument) => {
        replace(saved);
        setEditing(null);
        notifications.show({ message: t('instruments.saved', { name: saved.name || saved.isin }), color: 'teal' });
    };

    /** "Esposizione", plus where the weights come from: a fund page, or a fund page failing to read. */
    const exposureLabel = (i: Instrument) => {
        const source = i.exposureSource;
        if (!source) return t('exposure.action');
        const issuer = t(`exposure.source.issuers.${source.issuer}`);
        const status = source.error
            ? t('exposure.source.status.failing', { issuer, error: source.error })
            : t('exposure.source.status.linked', { issuer });
        return `${t('exposure.action')}: ${status}`;
    };

    const remove = (instrument: Instrument) =>
        modals.openConfirmModal({
            title: t('instruments.deleteTitle'),
            children: <Text size="sm">{t('instruments.deleteConfirm', { name: instrument.name || instrument.isin })}</Text>,
            labels: { confirm: t('instruments.remove'), cancel: t('common.cancel') },
            confirmProps: { color: 'red' },
            onConfirm: async () => {
                setRemoving(instrument.id);
                try {
                    await instrumentsApi.delete(instrument.id);
                    discardPendingLoad();
                    setInstruments(list => (list ?? []).filter(i => i.id !== instrument.id));
                } catch (err) {
                    // Coded problems (INSTRUMENT_IN_USE...) come back translated.
                    const message = onApiError(err);
                    if (message) notifications.show({ message, color: 'red' });
                } finally {
                    setRemoving(null);
                }
            },
        });

    const sorted = instruments
        ? [...instruments].sort((a, b) => (a.name || a.isin).localeCompare(b.name || b.isin, fmt.locale))
        : null;

    return (
        <>
            <PageHeader title={t('instruments.title')} description={t('instruments.managedNote')}>
                <Button leftSection={<IconPlus size={18} />} onClick={() => setEditing({ kind: 'add' })}>
                    {t('instruments.add')}
                </Button>
            </PageHeader>

            {listError && <ErrorAlert message={listError} onRetry={() => void loadInstruments()} />}
            {!sorted && !listError && <LoadingState />}
            {sorted && sorted.length === 0 && (
                <Empty title={t('instruments.empty')} description={t('instruments.emptyHint')} icon={<IconChartLine size={32} stroke={1.5} />} />
            )}
            {sorted && sorted.length > 0 && (
                <Stack gap="sm">
                    <Text size="sm" c="dimmed">
                        {t('investments.delayNote')}
                    </Text>
                    <Table.ScrollContainer minWidth={850}>
                        <Table striped highlightOnHover verticalSpacing="xs">
                            <Table.Thead>
                                <Table.Tr>
                                    <Table.Th>{t('instruments.columns.name')}</Table.Th>
                                    <Table.Th>{t('instruments.columns.symbol')}</Table.Th>
                                    <Table.Th>{t('instruments.columns.class')}</Table.Th>
                                    <Table.Th ta="right">{t('instruments.columns.tax')}</Table.Th>
                                    <Table.Th ta="right">{t('instruments.columns.lastQuote')}</Table.Th>
                                    <Table.Th>{t('instruments.columns.updated')}</Table.Th>
                                    <Table.Th>
                                        <VisuallyHidden>{t('common.actions')}</VisuallyHidden>
                                    </Table.Th>
                                </Table.Tr>
                            </Table.Thead>
                            <Table.Tbody>
                                {sorted.map(i => {
                                    const name = i.name || i.isin;
                                    const listing = [i.exchange, i.quote?.currency ?? i.currency].filter(Boolean).join(' · ');
                                    return (
                                        <Table.Tr key={i.id}>
                                            <Table.Td>
                                                <Text size="sm" fw={500}>
                                                    {name}
                                                </Text>
                                                <Text size="xs" c="dimmed">
                                                    {i.isin}
                                                </Text>
                                                {i.pending && (
                                                    <Badge size="xs" variant="light" color="gray" mt={2}>
                                                        {t('instruments.pending')}
                                                    </Badge>
                                                )}
                                            </Table.Td>
                                            <Table.Td>
                                                <Text size="sm">{i.symbol || DASH}</Text>
                                                {listing && (
                                                    <Text size="xs" c="dimmed">
                                                        {listing}
                                                    </Text>
                                                )}
                                            </Table.Td>
                                            <Table.Td>
                                                <Text size="sm">{t(`assetClasses.${i.assetClass}`)}</Text>
                                                {i.productType && (
                                                    <Text size="xs" c="dimmed">
                                                        {t(`instruments.productTypes.${i.productType}`)}
                                                    </Text>
                                                )}
                                            </Table.Td>
                                            <Table.Td ta="right">
                                                {fmt.toInput(taxRatePercent(i.taxRate))}%
                                                <Text size="xs" c="dimmed">
                                                    {t(`instruments.taxTreatments.${i.taxTreatment}`)}
                                                </Text>
                                            </Table.Td>
                                            <Table.Td ta="right">
                                                {fmt.price(i.quote?.price, i.quote?.currency ?? i.currency)}
                                                {i.quote?.source && (
                                                    <Text size="xs" c="dimmed">
                                                        {sourceLabel(i.quote.source)}
                                                    </Text>
                                                )}
                                            </Table.Td>
                                            <Table.Td>
                                                <Tooltip label={fmt.dateTime(i.quote?.quotedAt)} disabled={!i.quote}>
                                                    <span>{fmt.age(i.quote?.quotedAt, now)}</span>
                                                </Tooltip>
                                            </Table.Td>
                                            <Table.Td>
                                                <Group gap={4} wrap="nowrap">
                                                    <Tooltip label={exposureLabel(i)} multiline maw={320} style={{ overflowWrap: 'anywhere' }}>
                                                        <Indicator
                                                            inline
                                                            withBorder
                                                            {...EXPOSURE_INDICATOR[exposureSourceStatus(i.exposureSource)]}
                                                        >
                                                            <ActionIcon
                                                                variant="subtle"
                                                                color="gray"
                                                                onClick={() => setExposureOf(i)}
                                                                aria-label={`${exposureLabel(i)} (${name})`}
                                                            >
                                                                <IconWorld size={16} />
                                                            </ActionIcon>
                                                        </Indicator>
                                                    </Tooltip>
                                                    <Tooltip label={t('common.edit')}>
                                                        <ActionIcon
                                                            variant="subtle"
                                                            color="gray"
                                                            onClick={() => setEditing({ kind: 'tax', instrument: i })}
                                                            disabled={removing !== null}
                                                            aria-label={`${t('common.edit')} (${name})`}
                                                        >
                                                            <IconPencil size={16} />
                                                        </ActionIcon>
                                                    </Tooltip>
                                                    <Tooltip label={t('instruments.remove')}>
                                                        <ActionIcon
                                                            variant="subtle"
                                                            color="red"
                                                            onClick={() => remove(i)}
                                                            loading={removing === i.id}
                                                            disabled={removing !== null}
                                                            aria-label={`${t('instruments.remove')} (${name})`}
                                                        >
                                                            <IconTrash size={16} />
                                                        </ActionIcon>
                                                    </Tooltip>
                                                </Group>
                                            </Table.Td>
                                        </Table.Tr>
                                    );
                                })}
                            </Table.Tbody>
                        </Table>
                    </Table.ScrollContainer>
                </Stack>
            )}

            <Modal
                opened={editing !== null}
                onClose={() => setEditing(null)}
                title={
                    editing?.kind === 'tax'
                        ? t('instruments.edit', { name: editing.instrument.name || editing.instrument.isin })
                        : t('instruments.add')
                }
                size="md"
            >
                {editing?.kind === 'add' && <AddInstrumentForm onAdded={onAdded} onCancel={() => setEditing(null)} />}
                {editing?.kind === 'tax' && (
                    <InstrumentTaxForm
                        key={editing.instrument.id}
                        instrument={editing.instrument}
                        onSaved={onSaved}
                        onCancel={() => setEditing(null)}
                    />
                )}
            </Modal>

            <Modal
                opened={exposureOf !== null}
                onClose={() => setExposureOf(null)}
                title={t('exposure.title', { name: exposureOf ? exposureOf.name || exposureOf.isin : '' })}
                size="xl"
                fullScreen={isMobile}
                radius={isMobile ? 0 : 'md'}
            >
                {exposureOf !== null && (
                    <ExposureDetails key={exposureOf.id} instrument={exposureOf} onClose={() => setExposureOf(null)} />
                )}
            </Modal>
        </>
    );
}

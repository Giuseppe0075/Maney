import { useCallback, useRef, useState, type FormEvent } from 'react';
import {
    ActionIcon,
    Alert,
    Button,
    Group,
    Indicator,
    type IndicatorProps,
    Modal,
    Select,
    SimpleGrid,
    Stack,
    Table,
    Text,
    TextInput,
    Tooltip,
    VisuallyHidden,
} from '@mantine/core';
import { modals } from '@mantine/modals';
import { notifications } from '@mantine/notifications';
import {
    IconChartLine,
    IconExclamationMark,
    IconHistory,
    IconPencil,
    IconPlus,
    IconRefresh,
    IconSearch,
    IconTrash,
    IconWorld,
} from '@tabler/icons-react';
import { useMediaQuery } from '@mantine/hooks';
import { useTranslation } from 'react-i18next';
import { ApiError, errorCode } from '../api/client';
import { instrumentsApi } from '../api/instruments';
import { ExposureEditor } from '../components/analysis/ExposureEditor';
import { Empty, ErrorAlert, LoadingState, PageHeader } from '../components/states';
import { useData } from '../context/data';
import { useApiError, useFormError } from '../hooks/useApiError';
import { QUOTE_REFRESH_MS, useVisiblePolling } from '../hooks/useVisiblePolling';
import type { InstrumentExposure } from '../types/analysis';
import type { AssetClass, Instrument, InstrumentCandidate, InstrumentRequest, TaxTreatment } from '../types/investments';
import { exposureSourceStatus, type ExposureSourceStatus } from '../utils/exposureSource';
import { DASH, PERCENT_DECIMALS, parseDecimal, useFormat, type Formatters } from '../utils/format';
import { priceHistoryErrorKey, priceHistoryMessage } from '../utils/priceHistory';
import { priceSource } from '../utils/priceSource';
import { TAX_TREATMENTS, effectiveTaxTreatment } from '../utils/taxTreatment';

const ASSET_CLASSES: readonly AssetClass[] = ['EQUITY', 'BOND', 'COMMODITY', 'MONEY_MARKET', 'OTHER'];

const ISIN_PATTERN = /^[A-Z]{2}[A-Z0-9]{9}[0-9]$/;

/** A row action that is running; one at a time, so the others are disabled meanwhile. */
type RowAction = 'refresh' | 'history' | 'delete';

/** The mark on the "Esposizione" action: a dot when read from a fund page, an exclamation mark when that fails. */
const EXPOSURE_INDICATOR: Record<ExposureSourceStatus, IndicatorProps> = {
    none: { disabled: true },
    linked: { color: 'teal', size: 8, offset: 6 },
    failing: { color: 'orange', size: 14, offset: 6, label: <IconExclamationMark size={10} stroke={3} aria-hidden /> },
};

/** Tax rate fraction (0.26) as an editable percent ("26"), with the locale's decimal separator. */
const taxPercent = (rate: number, fmt: Formatters) => fmt.toInput(Math.round(rate * 10_000) / 100);

interface FormProps {
    /** The instrument being edited; absent for a new one. */
    instrument?: Instrument;
    onSaved: (instrument: Instrument) => void;
    onCancel: () => void;
}

/**
 * Add or edit an instrument. Prices come by ISIN; the lookup may fill venue, currency and an optional symbol, and every
 * field can also be typed by hand (an empty lookup just means manual entry).
 */
function InstrumentForm({ instrument, onSaved, onCancel }: FormProps) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [query, setQuery] = useState('');
    const [candidates, setCandidates] = useState<InstrumentCandidate[] | null>(null);
    const [lookupError, setLookupError] = useState<string | null>(null);
    const [searching, setSearching] = useState(false);
    const [isin, setIsin] = useState(instrument?.isin ?? '');
    const [name, setName] = useState(instrument?.name ?? '');
    const [symbol, setSymbol] = useState(instrument?.symbol ?? '');
    const [exchange, setExchange] = useState(instrument?.exchange ?? '');
    const [currency, setCurrency] = useState(instrument?.currency ?? 'EUR');
    const [assetClass, setAssetClass] = useState<AssetClass>(instrument?.assetClass ?? 'EQUITY');
    const [tax, setTax] = useState(() => (instrument ? taxPercent(instrument.taxRate, fmt) : '26'));
    // Null on a new instrument until the user picks one: meanwhile it follows the asset class.
    const [pickedTreatment, setPickedTreatment] = useState<TaxTreatment | null>(instrument ? instrument.taxTreatment : null);
    const taxTreatment = effectiveTaxTreatment(pickedTreatment, assetClass);
    const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const onApiError = useApiError();
    const toFormError = useFormError();

    const search = async () => {
        const q = query.trim();
        if (!q) return;
        setSearching(true);
        setLookupError(null);
        setCandidates(null);
        try {
            setCandidates(await instrumentsApi.lookup(q));
        } catch (err) {
            if (err instanceof ApiError && err.status === 503) {
                setLookupError(`${t('instruments.providerDown')} ${t('instruments.manualEntry')}`);
            } else {
                const message = onApiError(err);
                if (message) setLookupError(message);
            }
        } finally {
            setSearching(false);
        }
    };

    const use = (c: InstrumentCandidate) => {
        if (c.symbol) setSymbol(c.symbol);
        if (c.exchange) setExchange(c.exchange);
        if (c.currency) setCurrency(c.currency);
        if (!name.trim() && c.name) setName(c.name);
        const q = query.trim().toUpperCase();
        if (!instrument && !isin.trim() && ISIN_PATTERN.test(q)) setIsin(q);
    };

    const submit = async (e: FormEvent) => {
        e.preventDefault();
        setError(null);
        // The API takes the rate as a fraction with 4 decimals: 2 on the percentage.
        const { value: taxPct, error: taxError } = parseDecimal(tax, fmt.locale, PERCENT_DECIMALS);
        if (taxError === 'tooManyDecimals') {
            setFieldErrors({ taxRate: t('errors.tooManyDecimals', { count: PERCENT_DECIMALS }) });
            return;
        }
        if (taxPct == null || taxPct < 0 || taxPct > 100) {
            setFieldErrors({ taxRate: t('instruments.form.taxInvalid') });
            return;
        }
        setFieldErrors({});
        const body: InstrumentRequest = {
            isin: isin.trim().toUpperCase(),
            name: name.trim(),
            symbol: symbol.trim() || null,
            exchange: exchange.trim() || null,
            currency: currency.trim().toUpperCase(),
            assetClass,
            taxRate: Number((taxPct / 100).toFixed(4)),
            taxTreatment,
        };
        setBusy(true);
        try {
            onSaved(instrument ? await instrumentsApi.update(instrument.id, body) : await instrumentsApi.create(body));
        } catch (err) {
            if (errorCode(err) === 'DUPLICATE_ISIN') {
                setFieldErrors({ isin: t('errors.codes.DUPLICATE_ISIN') });
                return;
            }
            const result = toFormError(err);
            if (result) {
                setFieldErrors(result.fieldErrors);
                setError(Object.keys(result.fieldErrors).length > 0 ? t('errors.checkFields') : result.message);
            }
        } finally {
            setBusy(false);
        }
    };

    return (
        <Stack gap="md">
            <Group gap="xs" wrap="nowrap" align="flex-end">
                <TextInput
                    flex={1}
                    label={t('instruments.lookup')}
                    placeholder={t('instruments.lookupPlaceholder')}
                    value={query}
                    onChange={e => setQuery(e.currentTarget.value)}
                    onKeyDown={e => {
                        if (e.key === 'Enter') {
                            e.preventDefault();
                            void search();
                        }
                    }}
                    leftSection={<IconSearch size={16} />}
                />
                <Button variant="light" onClick={() => void search()} loading={searching} disabled={!query.trim()}>
                    {t('common.search')}
                </Button>
            </Group>
            {lookupError && <Alert color="orange" variant="light">{lookupError}</Alert>}
            {candidates && candidates.length === 0 && (
                <Text size="sm" c="dimmed">
                    {t('instruments.noResults')}
                </Text>
            )}
            {candidates && candidates.length > 0 && (
                <Table.ScrollContainer minWidth={560}>
                    <Table verticalSpacing={4} striped>
                        <Table.Thead>
                            <Table.Tr>
                                <Table.Th>{t('instruments.columns.symbol')}</Table.Th>
                                <Table.Th>{t('instruments.columns.name')}</Table.Th>
                                <Table.Th>{t('instruments.columns.exchange')}</Table.Th>
                                <Table.Th>{t('instruments.columns.currency')}</Table.Th>
                                <Table.Th>{t('instruments.columns.type')}</Table.Th>
                                <Table.Th>
                                    <VisuallyHidden>{t('common.actions')}</VisuallyHidden>
                                </Table.Th>
                            </Table.Tr>
                        </Table.Thead>
                        <Table.Tbody>
                            {candidates.map((c, index) => (
                                <Table.Tr key={index}>
                                    <Table.Td>{c.symbol ?? DASH}</Table.Td>
                                    <Table.Td>{c.name}</Table.Td>
                                    <Table.Td>{c.exchange}</Table.Td>
                                    <Table.Td>{c.currency}</Table.Td>
                                    <Table.Td>{c.type}</Table.Td>
                                    <Table.Td>
                                        <Button size="compact-xs" variant="light" onClick={() => use(c)}>
                                            {t('instruments.use')}
                                        </Button>
                                    </Table.Td>
                                </Table.Tr>
                            ))}
                        </Table.Tbody>
                    </Table>
                </Table.ScrollContainer>
            )}

            <form onSubmit={submit}>
                <Stack gap="sm">
                    <SimpleGrid cols={{ base: 1, xs: 2 }} spacing="sm">
                        <TextInput
                            label="ISIN"
                            value={isin}
                            onChange={e => setIsin(e.currentTarget.value)}
                            maxLength={12}
                            minLength={12}
                            disabled={instrument !== undefined}
                            required
                            error={fieldErrors.isin}
                        />
                        <TextInput
                            label={t('instruments.form.name')}
                            value={name}
                            onChange={e => setName(e.currentTarget.value)}
                            maxLength={255}
                            required
                            error={fieldErrors.name}
                        />
                        <TextInput
                            label={t('instruments.form.symbol')}
                            description={t('instruments.form.symbolHelp')}
                            value={symbol}
                            onChange={e => setSymbol(e.currentTarget.value)}
                            error={fieldErrors.symbol}
                        />
                        <TextInput
                            label={t('instruments.form.exchange')}
                            value={exchange}
                            onChange={e => setExchange(e.currentTarget.value)}
                            error={fieldErrors.exchange}
                        />
                        <TextInput
                            label={t('instruments.form.currency')}
                            value={currency}
                            maxLength={3}
                            onChange={e => setCurrency(e.currentTarget.value.toUpperCase())}
                            required
                            error={fieldErrors.currency}
                        />
                        <Select
                            label={t('instruments.form.assetClass')}
                            data={ASSET_CLASSES.map(value => ({ value, label: t(`assetClasses.${value}`) }))}
                            value={assetClass}
                            onChange={value => value && setAssetClass(value as AssetClass)}
                            allowDeselect={false}
                            error={fieldErrors.assetClass}
                        />
                        <TextInput
                            label={t('instruments.form.tax')}
                            inputMode="decimal"
                            value={tax}
                            onChange={e => setTax(e.currentTarget.value)}
                            required
                            error={fieldErrors.taxRate}
                            rightSection={<Text c="dimmed" size="sm">%</Text>}
                        />
                        <Select
                            label={t('instruments.form.taxTreatment')}
                            description={t(`instruments.taxTreatmentHelp.${taxTreatment}`)}
                            data={TAX_TREATMENTS.map(value => ({ value, label: t(`instruments.taxTreatments.${value}`) }))}
                            value={taxTreatment}
                            onChange={value => value && setPickedTreatment(value as TaxTreatment)}
                            allowDeselect={false}
                            error={fieldErrors.taxTreatment}
                        />
                    </SimpleGrid>
                    {error && (
                        <Alert color="red" variant="light">
                            {error}
                        </Alert>
                    )}
                    <Group justify="flex-end">
                        <Button variant="default" onClick={onCancel} disabled={busy}>
                            {t('common.cancel')}
                        </Button>
                        <Button type="submit" loading={busy}>
                            {t('common.save')}
                        </Button>
                    </Group>
                </Stack>
            </form>
        </Stack>
    );
}

/** The instrument catalog with latest quotes: add (with provider lookup), edit, delete and refresh now. */
export function InstrumentsPage() {
    const { t } = useTranslation();
    const sourceLabel = (source: string) => {
        const label = priceSource(source);
        if (label.key === 'google') return t('instruments.sources.google', { exchange: label.values.exchange });
        return label.key ? t(`instruments.sources.${label.key}`) : label.raw;
    };
    const fmt = useFormat();
    const [instruments, setInstruments] = useState<Instrument[] | null>(null);
    const [editing, setEditing] = useState<Instrument | 'new' | null>(null);
    /** The instrument whose country and sector weights are being edited. */
    const [exposureOf, setExposureOf] = useState<Instrument | null>(null);
    const isMobile = useMediaQuery('(max-width: 48em)');
    const [busy, setBusy] = useState<{ id: number; action: RowAction } | null>(null);
    /** Failure of the periodic list reload; action failures are shown as notifications. */
    const [listError, setListError] = useState<string | null>(null);
    const [now, setNow] = useState(() => Date.now());
    const requestSeq = useRef(0);
    const onApiError = useApiError();
    const { changed } = useData();

    // Reloading the list is also what makes the backend refresh stale quotes.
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

    const onSaved = (saved: Instrument) => {
        replace(saved);
        setEditing(null);
        notifications.show({ message: t('instruments.saved', { name: saved.name }), color: 'teal' });
    };

    const showError = (message: string) => notifications.show({ message, color: 'red' });

    /** A link, refresh or unlink in the exposure editor: the row's indicator follows at once. */
    const exposureChanged = (exposure: InstrumentExposure) => {
        discardPendingLoad();
        const source = exposure.source;
        setInstruments(list =>
            (list ?? []).map(i =>
                i.id === exposure.instrumentId
                    ? { ...i, exposureSource: source ? { issuer: source.issuer, error: source.error } : null }
                    : i,
            ),
        );
    };

    /** "Esposizione", plus where the weights come from: typed by hand, a fund page, or a fund page failing to read. */
    const exposureLabel = (i: Instrument) => {
        const source = i.exposureSource;
        if (!source) return t('exposure.action');
        const issuer = t(`exposure.source.issuers.${source.issuer}`);
        const status = source.error
            ? t('exposure.source.status.failing', { issuer, error: source.error })
            : t('exposure.source.status.linked', { issuer });
        return `${t('exposure.action')}: ${status}`;
    };

    const refresh = async (instrument: Instrument) => {
        setBusy({ id: instrument.id, action: 'refresh' });
        try {
            // The age of the new quote shows as "now"; the next poll moves it on.
            replace(await instrumentsApi.refresh(instrument.id));
        } catch (err) {
            if (err instanceof ApiError && err.status === 503) showError(t('instruments.providerDown'));
            else {
                const message = onApiError(err);
                if (message) showError(message);
            }
        } finally {
            setBusy(null);
        }
    };

    /** Daily closes from justETF, for the value chart and the returns; prices already stored are kept. */
    const loadHistory = async (instrument: Instrument) => {
        setBusy({ id: instrument.id, action: 'history' });
        try {
            const message = priceHistoryMessage(await instrumentsApi.loadHistory(instrument.id));
            const name = instrument.name;
            switch (message.key) {
                case 'nothingNew':
                    notifications.show({ message: t('instruments.history.nothingNew', { name }), color: 'blue' });
                    return;
                case 'loaded':
                    notifications.show({
                        message: t('instruments.history.loaded', {
                            count: message.count,
                            name,
                            from: fmt.date(message.from),
                            to: fmt.date(message.to),
                        }),
                        color: 'teal',
                    });
                    break;
                case 'loadedDay':
                    notifications.show({
                        message: t('instruments.history.loadedDay', { count: message.count, name, day: fmt.date(message.day) }),
                        color: 'teal',
                    });
                    break;
                case 'loadedNoRange':
                    notifications.show({ message: t('instruments.history.loadedNoRange', { count: message.count, name }), color: 'teal' });
                    break;
            }
            // New closes change the value chart, net worth history and returns wherever they are shown.
            changed();
            void loadInstruments();
        } catch (err) {
            const key = priceHistoryErrorKey(err);
            if (key) showError(t(`instruments.history.${key}`));
            else {
                const message = onApiError(err);
                if (message) showError(message);
            }
        } finally {
            setBusy(null);
        }
    };

    const remove = (instrument: Instrument) =>
        modals.openConfirmModal({
            title: t('instruments.deleteTitle'),
            children: <Text size="sm">{t('instruments.deleteConfirm', { name: instrument.name })}</Text>,
            labels: { confirm: t('common.delete'), cancel: t('common.cancel') },
            confirmProps: { color: 'red' },
            onConfirm: async () => {
                setBusy({ id: instrument.id, action: 'delete' });
                try {
                    await instrumentsApi.delete(instrument.id);
                    discardPendingLoad();
                    setInstruments(list => (list ?? []).filter(i => i.id !== instrument.id));
                } catch (err) {
                    // Coded problems (INSTRUMENT_IN_USE...) come back translated.
                    const message = onApiError(err);
                    if (message) showError(message);
                } finally {
                    setBusy(null);
                }
            },
        });

    const sorted = instruments ? [...instruments].sort((a, b) => a.name.localeCompare(b.name, fmt.locale)) : null;

    return (
        <>
            <PageHeader title={t('instruments.title')}>
                <Button leftSection={<IconPlus size={18} />} onClick={() => setEditing('new')}>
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
                                {sorted.map(i => (
                                    <Table.Tr key={i.id}>
                                        <Table.Td>
                                            <Text size="sm" fw={500}>
                                                {i.name}
                                            </Text>
                                            <Text size="xs" c="dimmed">
                                                {i.isin}
                                            </Text>
                                        </Table.Td>
                                        <Table.Td>
                                            <Text size="sm">{i.symbol ?? DASH}</Text>
                                            {i.exchange && (
                                                <Text size="xs" c="dimmed">
                                                    {i.exchange}
                                                </Text>
                                            )}
                                        </Table.Td>
                                        <Table.Td>{t(`assetClasses.${i.assetClass}`)}</Table.Td>
                                        <Table.Td ta="right">
                                            {taxPercent(i.taxRate, fmt)}%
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
                                                <Tooltip label={t('instruments.refreshNow')}>
                                                    <ActionIcon
                                                        variant="subtle"
                                                        color="gray"
                                                        onClick={() => void refresh(i)}
                                                        loading={busy?.id === i.id && busy.action !== 'history'}
                                                        disabled={busy !== null}
                                                        aria-label={t('instruments.refreshNow')}
                                                    >
                                                        <IconRefresh size={16} />
                                                    </ActionIcon>
                                                </Tooltip>
                                                <Tooltip label={t('instruments.history.action')}>
                                                    <ActionIcon
                                                        variant="subtle"
                                                        color="gray"
                                                        onClick={() => void loadHistory(i)}
                                                        loading={busy?.id === i.id && busy.action === 'history'}
                                                        disabled={busy !== null}
                                                        aria-label={`${t('instruments.history.action')} (${i.name})`}
                                                    >
                                                        <IconHistory size={16} />
                                                    </ActionIcon>
                                                </Tooltip>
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
                                                            disabled={busy !== null}
                                                            aria-label={`${exposureLabel(i)} (${i.name})`}
                                                        >
                                                            <IconWorld size={16} />
                                                        </ActionIcon>
                                                    </Indicator>
                                                </Tooltip>
                                                <Tooltip label={t('common.edit')}>
                                                    <ActionIcon
                                                        variant="subtle"
                                                        color="gray"
                                                        onClick={() => setEditing(i)}
                                                        disabled={busy !== null}
                                                        aria-label={t('common.edit')}
                                                    >
                                                        <IconPencil size={16} />
                                                    </ActionIcon>
                                                </Tooltip>
                                                <Tooltip label={t('common.delete')}>
                                                    <ActionIcon
                                                        variant="subtle"
                                                        color="red"
                                                        onClick={() => remove(i)}
                                                        disabled={busy !== null}
                                                        aria-label={t('common.delete')}
                                                    >
                                                        <IconTrash size={16} />
                                                    </ActionIcon>
                                                </Tooltip>
                                            </Group>
                                        </Table.Td>
                                    </Table.Tr>
                                ))}
                            </Table.Tbody>
                        </Table>
                    </Table.ScrollContainer>
                </Stack>
            )}

            <Modal
                opened={editing !== null}
                onClose={() => setEditing(null)}
                title={editing === 'new' ? t('instruments.add') : t('instruments.edit', { name: editing?.name ?? '' })}
                size="xl"
            >
                {editing !== null && (
                    <InstrumentForm
                        key={editing === 'new' ? 'new' : editing.id}
                        instrument={editing === 'new' ? undefined : editing}
                        onSaved={onSaved}
                        onCancel={() => setEditing(null)}
                    />
                )}
            </Modal>

            <Modal
                opened={exposureOf !== null}
                onClose={() => setExposureOf(null)}
                title={t('exposure.title', { name: exposureOf?.name ?? '' })}
                size="xl"
                fullScreen={isMobile}
                radius={isMobile ? 0 : 'md'}
            >
                {exposureOf !== null && (
                    <ExposureEditor
                        key={exposureOf.id}
                        instrument={exposureOf}
                        onSaved={() => setExposureOf(null)}
                        onChanged={exposureChanged}
                        onCancel={() => setExposureOf(null)}
                    />
                )}
            </Modal>
        </>
    );
}

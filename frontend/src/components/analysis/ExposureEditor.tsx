import { useCallback, useMemo, useState, type FormEvent } from 'react';
import {
    ActionIcon,
    Alert,
    Anchor,
    Button,
    Divider,
    Group,
    Input,
    Select,
    SimpleGrid,
    Stack,
    Text,
    TextInput,
    Title,
    Tooltip,
    VisuallyHidden,
    type ComboboxItem,
    type OptionsFilter,
} from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconAlertTriangle, IconExternalLink, IconLink, IconLinkOff, IconPencil, IconPlus, IconRefresh, IconX } from '@tabler/icons-react';
import type { TFunction } from 'i18next';
import { useTranslation } from 'react-i18next';
import { ApiError, errorCode } from '../../api/client';
import { instrumentsApi } from '../../api/instruments';
import { useFormError } from '../../hooks/useApiError';
import { useLoad } from '../../hooks/useLoad';
import { SECTORS, type ExposureWeight, type InstrumentExposure } from '../../types/analysis';
import type { AssetClass } from '../../types/investments';
import {
    fieldErrorEntry,
    MAX_EXPOSURE_ROWS,
    validateExposure,
    type ExposureRow,
    type ExposureRowError,
    type ExposureValidation,
} from '../../utils/analysis';
import { countryName, countryOptions, isCountryCode, matchesCountry } from '../../utils/countries';
import { pageHint } from '../../utils/exposureSource';
import { useFormat } from '../../utils/format';
import { ErrorAlert, LoadingState } from '../states';
import { sectorLabel } from './labels';

type ListName = 'countries' | 'sectors';
const LISTS: readonly ListName[] = ['countries', 'sectors'];
/** The `dimension` an EXPOSURE_KEY or EXPOSURE_TOTAL problem names, and the list it is about. */
const LIST_OF_DIMENSION: Record<string, ListName> = { COUNTRY: 'countries', SECTOR: 'sectors' };

/** The API's message for one row, on its key or on its weight. */
type RowApiError = { key?: string; weight?: string };

const emptyRow = (id: number): ExposureRow => ({ id, key: null, weight: '' });
const nextId = (rows: ExposureRow[]) => rows.reduce((max, row) => Math.max(max, row.id), -1) + 1;

const countryFilter: OptionsFilter = ({ options, search }) =>
    (options as ComboboxItem[]).filter(option => matchesCountry(option, search));

interface ListProps {
    title: string;
    keyLabel: string;
    addLabel: string;
    rows: ExposureRow[];
    onChange: (rows: ExposureRow[]) => void;
    options: ComboboxItem[];
    filter?: OptionsFilter;
    validation: ExposureValidation;
    /** The API's messages for single rows, by row id. */
    rowErrors: Record<number, RowApiError>;
    /** A problem with the whole list (EXPOSURE_KEY, EXPOSURE_TOTAL...). */
    error: string | null;
    /** A remark under the list. */
    note?: string;
}

function WeightList({ title, keyLabel, addLabel, rows, onChange, options, filter, validation, rowErrors, error, note }: ListProps) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const used = new Set(rows.map(r => r.key).filter(Boolean));
    const errorText = (e: ExposureRowError | null) => (e ? t(`exposure.errors.${e}`) : undefined);
    const setRow = (id: number, change: Partial<ExposureRow>) => onChange(rows.map(row => (row.id === id ? { ...row, ...change } : row)));
    const editing = rows.some(r => r.key != null || r.weight.trim() !== '');
    const overHundred = validation.total > 100;

    return (
        <Stack gap="xs">
            <Title order={3} size="h5">
                {title}
            </Title>
            {rows.map((row, index) => {
                const rowError = validation.rowErrors[index];
                const keyError = rowError === 'key' || rowError === 'duplicate';
                return (
                    <Group key={row.id} gap="xs" align="flex-start" wrap="nowrap">
                        <Select
                            flex={1}
                            miw={0}
                            aria-label={`${keyLabel} ${index + 1}`}
                            placeholder={keyLabel}
                            data={options.map(o => ({ ...o, disabled: o.value !== row.key && used.has(o.value) }))}
                            value={row.key}
                            onChange={value => setRow(row.id, { key: value })}
                            searchable
                            filter={filter}
                            nothingFoundMessage={t('exposure.nothingFound')}
                            error={rowErrors[row.id]?.key ?? (keyError ? errorText(rowError) : undefined)}
                            comboboxProps={{ withinPortal: true }}
                        />
                        <TextInput
                            w={104}
                            aria-label={`${t('exposure.weight')} ${index + 1}`}
                            placeholder="0"
                            inputMode="decimal"
                            autoComplete="off"
                            value={row.weight}
                            onChange={e => setRow(row.id, { weight: e.currentTarget.value })}
                            rightSection={<Text size="sm" c="dimmed">%</Text>}
                            error={
                                rowErrors[row.id]?.weight ??
                                // Not on a row still blank, but as soon as it has a key or a typed value.
                                ((row.weight.trim() !== '' || row.key != null) && !keyError ? errorText(rowError) : undefined)
                            }
                        />
                        <ActionIcon
                            variant="subtle"
                            color="gray"
                            size="lg"
                            mt={2}
                            aria-label={`${t('exposure.removeRow')} ${index + 1}`}
                            onClick={() => onChange(rows.filter(r => r.id !== row.id))}
                        >
                            <IconX size={16} />
                        </ActionIcon>
                    </Group>
                );
            })}
            <Group justify="space-between" gap="xs" wrap="wrap">
                <Button
                    variant="subtle"
                    size="compact-sm"
                    leftSection={<IconPlus size={14} />}
                    onClick={() => onChange([...rows, emptyRow(nextId(rows))])}
                    disabled={rows.length >= Math.min(MAX_EXPOSURE_ROWS, options.length)}
                >
                    {addLabel}
                </Button>
                {editing && (
                    <Text size="sm" aria-live="polite" style={{ fontVariantNumeric: 'tabular-nums' }}>
                        <Text span inherit fw={600}>
                            {t('exposure.total', { total: fmt.pct(validation.total) })}
                        </Text>
                        <Text span inherit c="dimmed">
                            {' · '}
                            {t('exposure.other', { other: fmt.pct(validation.other) })}
                        </Text>
                    </Text>
                )}
            </Group>
            {overHundred && (
                <Group gap={6} wrap="nowrap" c={validation.overTotal ? 'red' : 'orange'} role="alert">
                    <IconAlertTriangle size={16} aria-hidden style={{ flexShrink: 0 }} />
                    <Text size="sm" c="inherit">
                        {t('exposure.overTotal')}
                    </Text>
                </Group>
            )}
            {error && (
                <Text size="sm" c="red" role="alert">
                    {error}
                </Text>
            )}
            {note && (
                <Text size="xs" c="dimmed">
                    {note}
                </Text>
            )}
        </Stack>
    );
}

const initialRows = (weights: ExposureWeight[], toInput: (value: number) => string): ExposureRow[] =>
    weights.length > 0 ? weights.map((w, id) => ({ id, key: w.key, weight: toInput(w.weight) })) : [emptyRow(0)];

interface FormProps {
    name: string;
    assetClass: AssetClass;
    exposure: InstrumentExposure;
    onSaved: (saved: InstrumentExposure) => void;
    /** The instrument was linked to a fund page meanwhile (EXPOSURE_LINKED): its weights as they are now. */
    onLinkedMeanwhile: (current: InstrumentExposure) => void;
    onCancel: () => void;
    /** The lists to type; the others are not sent, so they stay as they are. Both by default. */
    lists?: readonly ListName[];
}

function ExposureForm({ name, assetClass, exposure, onSaved, onLinkedMeanwhile, onCancel, lists: shown = LISTS }: FormProps) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const toFormError = useFormError();
    const [rows, setRows] = useState<Record<ListName, ExposureRow[]>>(() => ({
        countries: initialRows(exposure.countries, fmt.toInput),
        sectors: initialRows(exposure.sectors, fmt.toInput),
    }));
    const [rowErrors, setRowErrors] = useState<Record<ListName, Record<number, RowApiError>>>({ countries: {}, sectors: {} });
    const [listErrors, setListErrors] = useState<Record<ListName, string | null>>({ countries: null, sectors: null });
    const [formError, setFormError] = useState<string | null>(null);
    const [attempted, setAttempted] = useState(false);
    const [busy, setBusy] = useState(false);

    const validation: Record<ListName, ExposureValidation> = {
        countries: validateExposure(rows.countries, fmt.locale),
        sectors: validateExposure(rows.sectors, fmt.locale),
    };
    const blocked = shown.some(list => validation[list].weights == null || validation[list].overTotal);

    // Keys saved before but missing from the lists (a code the browser doesn't know) still show, under their code.
    const countryList = useMemo(() => {
        const base: ComboboxItem[] = countryOptions(fmt.locale);
        const extra = exposure.countries
            .filter(w => !isCountryCode(w.key))
            .map(w => ({ value: w.key, label: countryName(w.key, fmt.locale) }));
        return [...base, ...extra];
    }, [exposure.countries, fmt.locale]);
    const sectorList = useMemo(() => {
        const base: ComboboxItem[] = SECTORS.map(value => ({ value, label: sectorLabel(t, value) })).sort((a, b) =>
            a.label.localeCompare(b.label, fmt.locale),
        );
        const extra = exposure.sectors
            .filter(w => !(SECTORS as readonly string[]).includes(w.key))
            .map(w => ({ value: w.key, label: w.key }));
        return [...base, ...extra];
    }, [exposure.sectors, t, fmt.locale]);

    const change = (list: ListName, next: ExposureRow[]) => {
        setRows(previous => ({ ...previous, [list]: next }));
        setRowErrors(previous => ({ ...previous, [list]: {} }));
        setListErrors(previous => ({ ...previous, [list]: null }));
        setFormError(null);
    };

    /**
     * The list a coded problem is about: the problem's `dimension`, else worked out from what was sent; null when it
     * can't be told.
     */
    const listFor = (code: string | null, dimension: unknown): ListName | null => {
        if (code !== 'EXPOSURE_KEY' && code !== 'EXPOSURE_TOTAL') return null;
        if (typeof dimension === 'string' && LIST_OF_DIMENSION[dimension]) return LIST_OF_DIMENSION[dimension];
        if (code === 'EXPOSURE_TOTAL') return validation.countries.total >= validation.sectors.total ? 'countries' : 'sectors';
        if (rows.countries.some(r => r.key != null && !isCountryCode(r.key))) return 'countries';
        if (rows.sectors.some(r => r.key != null && !(SECTORS as readonly string[]).includes(r.key))) return 'sectors';
        return null;
    };

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        if (busy) return;
        setAttempted(true);
        const countries = validation.countries.weights ?? [];
        const sectors = validation.sectors.weights ?? [];
        if (blocked) return;
        setBusy(true);
        setFormError(null);
        try {
            const saved = await instrumentsApi.saveExposure(exposure.instrumentId, {
                ...(shown.includes('countries') && { countries: countries.map(({ key, weight }) => ({ key, weight })) }),
                ...(shown.includes('sectors') && { sectors: sectors.map(({ key, weight }) => ({ key, weight })) }),
            });
            notifications.show({ message: t('exposure.saved', { name }), color: 'teal' });
            onSaved(saved);
        } catch (err) {
            const result = toFormError(err);
            if (!result) return;
            if (errorCode(err) === 'EXPOSURE_LINKED') {
                // The other user linked the page (or it now publishes this list): show the weights as they are now.
                try {
                    const current = await instrumentsApi.exposure(exposure.instrumentId);
                    notifications.show({ message: result.message, color: 'orange' });
                    onLinkedMeanwhile(current);
                } catch {
                    setFormError(result.message);
                }
                return;
            }
            const sent = { countries, sectors };
            const nextRowErrors: Record<ListName, Record<number, RowApiError>> = { countries: {}, sectors: {} };
            const nextListErrors: Record<ListName, string | null> = { countries: null, sectors: null };
            const unplaced: string[] = [];
            // Bean Validation names the entry ("countries[2].weight"): the message goes on that row.
            for (const [field, message] of Object.entries(result.fieldErrors)) {
                const list = LISTS.find(l => field.startsWith(l));
                const entry = list ? fieldErrorEntry(field, list) : null;
                const rowId = list && entry != null ? sent[list][entry]?.rowId : undefined;
                if (list && rowId != null) {
                    nextRowErrors[list][rowId] = { ...nextRowErrors[list][rowId], [field.endsWith('.key') ? 'key' : 'weight']: message };
                }
                else if (list) nextListErrors[list] = message;
                else unplaced.push(message);
            }
            const code = errorCode(err);
            const problem = err instanceof ApiError ? err.problem : {};
            const codeList = listFor(code, problem.dimension);
            // EXPOSURE_KEY names the row (0-based, in the list as sent): the message goes on its key.
            const keyRowId =
                code === 'EXPOSURE_KEY' && codeList && typeof problem.index === 'number'
                    ? sent[codeList][problem.index]?.rowId
                    : undefined;
            if (codeList && keyRowId != null) nextRowErrors[codeList][keyRowId] = { key: result.message };
            else if (codeList) nextListErrors[codeList] = result.message;
            else if (Object.keys(result.fieldErrors).length === 0 || unplaced.length > 0) {
                setFormError(unplaced.length > 0 ? `${result.message} (${unplaced.join('; ')})` : result.message);
            }
            setRowErrors(nextRowErrors);
            setListErrors(nextListErrors);
        } finally {
            setBusy(false);
        }
    };

    return (
        <form onSubmit={submit} noValidate>
            <Stack gap="md">
                <Stack gap={4}>
                    <Text size="sm" c="dimmed">
                        {t('exposure.hint')}
                    </Text>
                    {shown.length === LISTS.length && (
                        <Text size="xs" c="dimmed">
                            {exposure.updatedAt ? t('exposure.updated', { date: fmt.dateTime(exposure.updatedAt) }) : t('exposure.never')}
                        </Text>
                    )}
                </Stack>
                <SimpleGrid cols={{ base: 1, sm: shown.length }} spacing="lg" verticalSpacing="lg">
                    {shown.includes('countries') && (
                        <WeightList
                            title={t('exposure.countries')}
                            keyLabel={t('exposure.country')}
                            addLabel={t('exposure.addCountry')}
                            rows={rows.countries}
                            onChange={next => change('countries', next)}
                            options={countryList}
                            filter={countryFilter}
                            validation={validation.countries}
                            rowErrors={rowErrors.countries}
                            error={listErrors.countries}
                        />
                    )}
                    {shown.includes('sectors') && (
                        <WeightList
                            title={t('exposure.sectors')}
                            keyLabel={t('exposure.sector')}
                            addLabel={t('exposure.addSector')}
                            rows={rows.sectors}
                            onChange={next => change('sectors', next)}
                            options={sectorList}
                            validation={validation.sectors}
                            rowErrors={rowErrors.sectors}
                            error={listErrors.sectors}
                            note={nonEquitySectorsNote(t, assetClass)}
                        />
                    )}
                </SimpleGrid>
                {formError && (
                    <Alert color="red" variant="light">
                        {formError}
                    </Alert>
                )}
                {attempted && blocked && (
                    <Text size="sm" c="red" role="alert">
                        {t('exposure.blocked')}
                    </Text>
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
    );
}

/** The message for a failed link, refresh or unlink; null after a 401 (the login page is on its way). */
function useSourceError() {
    const { t } = useTranslation();
    const toFormError = useFormError();
    return (err: unknown, pasted?: string): string | null => {
        if (err instanceof ApiError) {
            const code = errorCode(err);
            const { pageIsin, detail } = err.problem;
            if (code === 'EXPOSURE_ISIN_MISMATCH' && typeof pageIsin === 'string') {
                return t('exposure.source.errors.isinMismatch', { pageIsin });
            }
            // The same refusal, explained for the slip people make most: the Italian page instead of the English one.
            if (code === 'EXPOSURE_SOURCE_URL' && pasted !== undefined && pageHint(pasted).hint === 'localized') {
                return t('exposure.source.hints.localized');
            }
            if (code === 'EXPOSURE_FETCH' && detail) return t('exposure.source.errors.fetch', { detail });
            if (err.status === 429) return t('exposure.source.errors.cooldown');
            if (err.status === 503 && err.code == null) return t('exposure.source.errors.unavailable');
        }
        return toFormError(err)?.message ?? null;
    };
}

interface SourceProps {
    name: string;
    exposure: InstrumentExposure;
    /** A link, refresh or unlink changed the instrument's exposure: its weights and link as they are now. */
    onChanged: (next: InstrumentExposure) => void;
}

/** The field to link the issuer's fund page. */
function LinkSource({ name, exposure, onChanged }: SourceProps) {
    const { t } = useTranslation();
    const sourceError = useSourceError();
    const [url, setUrl] = useState('');
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState<string | null>(null);
    const hint = pageHint(url).hint;
    const hintText =
        hint === 'notUrl' || hint === 'otherSite' || hint === 'localized' || hint === 'noIsin' ? t(`exposure.source.hints.${hint}`) : null;

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        const pasted = url.trim();
        if (busy || !pasted) return;
        setBusy(true);
        setError(null);
        try {
            const next = await instrumentsApi.linkExposureSource(exposure.instrumentId, { url: pasted });
            notifications.show({ message: t('exposure.source.linked', { name }), color: 'teal' });
            onChanged(next);
        } catch (err) {
            setError(sourceError(err, pasted));
        } finally {
            setBusy(false);
        }
    };

    return (
        <form onSubmit={submit} noValidate>
            <Input.Wrapper
                id={`exposure-source-${exposure.instrumentId}`}
                label={t('exposure.source.field')}
                description={t('exposure.source.fieldHint')}
                error={error ?? undefined}
                inputWrapperOrder={['label', 'description', 'input', 'error']}
            >
                <Group gap="xs" align="flex-end" wrap="nowrap">
                    <Input
                        flex={1}
                        miw={0}
                        type="url"
                        inputMode="url"
                        autoComplete="off"
                        spellCheck={false}
                        placeholder={t('exposure.source.placeholder')}
                        value={url}
                        onChange={e => {
                            setUrl(e.currentTarget.value);
                            setError(null);
                        }}
                        maxLength={500}
                        error={error !== null}
                    />
                    <Button type="submit" leftSection={<IconLink size={16} />} loading={busy} disabled={!url.trim()}>
                        {t('exposure.source.link')}
                    </Button>
                </Group>
            </Input.Wrapper>
            {hintText && !error && (
                <Text size="xs" c="orange" mt={4} aria-live="polite">
                    {hintText}
                </Text>
            )}
        </form>
    );
}

/** The linked page: where the weights come from and how fresh they are, with refresh and unlink. */
function LinkedSource({ name, exposure, onChanged }: SourceProps) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const sourceError = useSourceError();
    // Mounted again whenever the link changes (see ExposureEditor), so the age is as of the last change.
    const [now] = useState(() => Date.now());
    const [busy, setBusy] = useState<'refresh' | 'unlink' | null>(null);
    const [error, setError] = useState<string | null>(null);
    const source = exposure.source;
    if (!source) return null;
    const issuer = t(`exposure.source.issuers.${source.issuer}`);
    const id = exposure.instrumentId;

    const refresh = async () => {
        if (busy) return;
        setBusy('refresh');
        setError(null);
        try {
            const next = await instrumentsApi.refreshExposureSource(id);
            notifications.show({ message: t('exposure.source.refreshed', { name }), color: 'teal' });
            onChanged(next);
        } catch (err) {
            const message = sourceError(err);
            if (message === null) return;
            if (errorCode(err) === 'EXPOSURE_FETCH') {
                // The failure is recorded on the link: load it, so the warning below and the instrument list show it.
                try {
                    const current = await instrumentsApi.exposure(id);
                    notifications.show({ message, color: 'red' });
                    onChanged(current);
                    return;
                } catch {
                    // Shown below instead.
                }
            }
            setError(message);
        } finally {
            setBusy(null);
        }
    };

    const unlink = async () => {
        if (busy) return;
        setBusy('unlink');
        setError(null);
        try {
            const next = await instrumentsApi.unlinkExposureSource(id);
            notifications.show({ message: t('exposure.source.unlinked'), color: 'teal' });
            onChanged(next);
        } catch (err) {
            setError(sourceError(err));
        } finally {
            setBusy(null);
        }
    };

    const line = source.asOf
        ? t('exposure.source.line', { issuer, date: fmt.date(source.asOf) })
        : t('exposure.source.lineNoDate', { issuer });

    return (
        <Stack gap="xs">
            <Group justify="space-between" align="flex-start" gap="sm">
                <Stack gap={2} miw={0}>
                    <Text size="sm" fw={500}>
                        {line}
                        {source.fetchedAt && (
                            <>
                                {' · '}
                                <Tooltip label={fmt.dateTime(source.fetchedAt)}>
                                    <Text span inherit fw={400} c="dimmed">
                                        {t(source.error ? 'exposure.source.attempted' : 'exposure.source.fetched', {
                                            age: fmt.age(source.fetchedAt, now),
                                        })}
                                    </Text>
                                </Tooltip>
                            </>
                        )}
                    </Text>
                    <Anchor href={source.url} target="_blank" rel="noopener noreferrer" size="xs" style={{ overflowWrap: 'anywhere' }}>
                        <Group component="span" gap={4} wrap="nowrap" display="inline-flex">
                            {t('exposure.source.open', { issuer })}
                            <IconExternalLink size={12} aria-hidden />
                            <VisuallyHidden>{` (${t('exposure.source.newTab')})`}</VisuallyHidden>
                        </Group>
                    </Anchor>
                </Stack>
                <Group gap="xs">
                    <Button
                        variant="light"
                        size="xs"
                        leftSection={<IconRefresh size={14} />}
                        onClick={() => void refresh()}
                        loading={busy === 'refresh'}
                        disabled={busy === 'unlink'}
                    >
                        {t('exposure.source.refresh')}
                    </Button>
                    <Button
                        variant="subtle"
                        color="gray"
                        size="xs"
                        leftSection={<IconLinkOff size={14} />}
                        onClick={() => void unlink()}
                        loading={busy === 'unlink'}
                        disabled={busy === 'refresh'}
                    >
                        {t('exposure.source.unlink')}
                    </Button>
                </Group>
            </Group>
            {source.error && (
                <Alert color="orange" variant="light" icon={<IconAlertTriangle size={18} />} p="xs">
                    <Text size="sm" style={{ overflowWrap: 'anywhere' }}>
                        {t('exposure.source.lastError', { error: source.error })}
                    </Text>
                </Alert>
            )}
            {error && (
                <Alert color="red" variant="light" p="xs" role="alert">
                    {error}
                </Alert>
            )}
        </Stack>
    );
}

/**
 * Why a non-equity instrument needs no sectors: without them the analysis counts it under its asset class (and the
 * backend ignores the issuer's sectors for it). Undefined for equity.
 */
const nonEquitySectorsNote = (t: TFunction, assetClass: AssetClass) =>
    assetClass === 'EQUITY' ? undefined : t('exposure.nonEquitySectors', { name: t(`assetClasses.${assetClass}`) });

/** A list of weights read from the fund page, with the remainder up to 100% ("Altro"). */
function ReadOnlyWeights({
    title,
    weights,
    label,
    note,
    empty,
}: {
    title: string;
    weights: ExposureWeight[];
    label: (key: string) => string;
    note?: string;
    /** Shown instead of "no weights" when the list is empty. */
    empty?: string;
}) {
    const { t } = useTranslation();
    const fmt = useFormat();
    // In hundredths, so the sum of 2-decimal weights is exact.
    const total = weights.reduce((sum, w) => sum + Math.round(w.weight * 100), 0) / 100;
    return (
        <Stack gap={6}>
            <Title order={3} size="h5">
                {title}
            </Title>
            {weights.length === 0 ? (
                <Text size="sm" c="dimmed">
                    {empty ?? t('exposure.source.noWeights')}
                </Text>
            ) : (
                <Stack gap={2} component="ul" m={0} p={0} style={{ listStyle: 'none' }}>
                    {weights.map(w => (
                        <Group key={w.key} component="li" justify="space-between" gap="xs" wrap="nowrap">
                            <Text size="sm" truncate>
                                {label(w.key)}
                            </Text>
                            <Text size="sm" style={{ fontVariantNumeric: 'tabular-nums', flexShrink: 0 }}>
                                {fmt.pct(w.weight)}
                            </Text>
                        </Group>
                    ))}
                </Stack>
            )}
            {weights.length > 0 && total < 100 && (
                <Text size="sm" c="dimmed" style={{ fontVariantNumeric: 'tabular-nums' }}>
                    {t('exposure.other', { other: fmt.pct(Math.round((100 - total) * 100) / 100) })}
                </Text>
            )}
            {note && (
                <Text size="xs" c="dimmed">
                    {note}
                </Text>
            )}
        </Stack>
    );
}

/** The note under sectors read from a page that converts them (Vanguard's ICB, justETF's own classification). */
function sectorNote(t: TFunction, exposure: InstrumentExposure): string | undefined {
    if (exposure.sectors.length === 0) return undefined;
    const from = exposure.sectorsOrigin === 'JUSTETF' ? 'JUSTETF' : exposure.sectorsOrigin === 'PAGE' ? exposure.source?.issuer : null;
    if (from === 'VANGUARD') return t('exposure.source.icb');
    if (from === 'JUSTETF') return t('exposure.source.justEtf');
    return undefined;
}

interface LinkedListProps {
    list: ListName;
    name: string;
    exposure: InstrumentExposure;
    /** Whether the analysis uses this list (sectors only for equity). */
    used: boolean;
    onType: () => void;
    onChanged: (next: InstrumentExposure) => void;
}

/**
 * Where a list comes from while linked, and what can be done with it: the page's own list is read-only; one the page
 * doesn't publish comes from justETF or can be typed, and typed weights can be given back to the automatic data.
 */
function LinkedListOrigin({ list, name, exposure, used, onType, onChanged }: LinkedListProps) {
    const { t } = useTranslation();
    const toFormError = useFormError();
    const sourceError = useSourceError();
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState<string | null>(null);
    const origin = list === 'countries' ? exposure.countriesOrigin : exposure.sectorsOrigin;
    if (origin === 'PAGE' || (origin === null && !used)) return null;

    const automatic = async () => {
        if (busy) return;
        setBusy(true);
        setError(null);
        try {
            const id = exposure.instrumentId;
            const values = { list: t(`exposure.${list}`), name };
            let next = await instrumentsApi.saveExposure(id, { [list]: [] });
            try {
                // Read now when allowed; otherwise the next background update does it.
                next = await instrumentsApi.refreshExposureSource(id);
            } catch (err) {
                const message = sourceError(err);
                if (message === null) return;
                if (errorCode(err) === 'EXPOSURE_FETCH') {
                    // The failure is recorded on the link: show it as it is now.
                    next = await instrumentsApi.exposure(id).catch(() => next);
                    notifications.show({ message, color: 'red' });
                } else {
                    notifications.show({ message: t('exposure.source.automaticLater', values), color: 'blue' });
                }
                onChanged(next);
                return;
            }
            if (next.source?.error) {
                notifications.show({ message: t('exposure.source.lastError', { error: next.source.error }), color: 'orange' });
            } else {
                notifications.show({ message: t('exposure.source.automaticDone', values), color: 'teal' });
            }
            onChanged(next);
        } catch (err) {
            setError(toFormError(err)?.message ?? null);
        } finally {
            setBusy(false);
        }
    };

    return (
        <Stack gap={4}>
            <Text size="xs" c="dimmed">
                {origin ? t(`exposure.source.origin.${origin}`) : t('exposure.source.origin.none')}
            </Text>
            {origin === 'JUSTETF' && exposure.justEtfUrl && (
                <Anchor href={exposure.justEtfUrl} target="_blank" rel="noopener noreferrer" size="xs">
                    <Group component="span" gap={4} wrap="nowrap" display="inline-flex">
                        {t('exposure.source.openJustEtf')}
                        <IconExternalLink size={12} aria-hidden />
                        <VisuallyHidden>{` (${t('exposure.source.newTab')})`}</VisuallyHidden>
                    </Group>
                </Anchor>
            )}
            <Group gap="xs">
                <Button variant="light" size="compact-sm" leftSection={<IconPencil size={14} />} onClick={onType} disabled={busy}>
                    {origin === 'TYPED' ? t('exposure.source.edit') : t('exposure.source.type')}
                </Button>
                {origin === 'TYPED' && (
                    <Tooltip label={t('exposure.source.automaticHint')} multiline w={260}>
                        <Button
                            variant="subtle"
                            color="gray"
                            size="compact-sm"
                            leftSection={<IconRefresh size={14} />}
                            onClick={() => void automatic()}
                            loading={busy}
                        >
                            {t('exposure.source.automatic')}
                        </Button>
                    </Tooltip>
                )}
            </Group>
            {error && (
                <Text size="sm" c="red" role="alert">
                    {error}
                </Text>
            )}
        </Stack>
    );
}

/**
 * The weights while linked: the page's lists are read-only, since it replaces them on every refresh; a list it
 * doesn't publish can be typed, one at a time.
 */
function LinkedWeights({
    name,
    exposure,
    assetClass,
    onChanged,
    onClose,
}: {
    name: string;
    exposure: InstrumentExposure;
    assetClass: AssetClass;
    onChanged: (next: InstrumentExposure) => void;
    onClose: () => void;
}) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [typing, setTyping] = useState<ListName | null>(null);
    if (typing) {
        return (
            <ExposureForm
                name={name}
                assetClass={assetClass}
                exposure={exposure}
                lists={[typing]}
                onSaved={saved => {
                    setTyping(null);
                    onChanged(saved);
                }}
                onLinkedMeanwhile={current => {
                    setTyping(null);
                    onChanged(current);
                }}
                onCancel={() => setTyping(null)}
            />
        );
    }
    return (
        <Stack gap="md">
            <Text size="sm" c="dimmed">
                {t('exposure.source.readOnly')}
            </Text>
            <SimpleGrid cols={{ base: 1, sm: 2 }} spacing="lg" verticalSpacing="lg">
                <Stack gap="xs">
                    <ReadOnlyWeights title={t('exposure.countries')} weights={exposure.countries} label={key => countryName(key, fmt.locale)} />
                    <LinkedListOrigin
                        list="countries"
                        name={name}
                        exposure={exposure}
                        used
                        onType={() => setTyping('countries')}
                        onChanged={onChanged}
                    />
                </Stack>
                <Stack gap="xs">
                    <ReadOnlyWeights
                        title={t('exposure.sectors')}
                        weights={exposure.sectors}
                        label={key => sectorLabel(t, key)}
                        note={sectorNote(t, exposure)}
                        empty={nonEquitySectorsNote(t, assetClass)}
                    />
                    <LinkedListOrigin
                        list="sectors"
                        name={name}
                        exposure={exposure}
                        used={assetClass === 'EQUITY'}
                        onType={() => setTyping('sectors')}
                        onChanged={onChanged}
                    />
                </Stack>
            </SimpleGrid>
            <Group justify="flex-end">
                <Button variant="default" onClick={onClose}>
                    {t('common.close')}
                </Button>
            </Group>
        </Stack>
    );
}

/** The instrument whose weights are edited; the asset class tells whether sectors matter. */
export interface ExposureEditorInstrument {
    id: number;
    name: string;
    assetClass: AssetClass;
}

/**
 * Country and sector weights of one instrument: read from the issuer's fund page once it is linked (justETF filling
 * what it doesn't publish), or typed from the factsheet in two lists with a running total and the remainder ("Altro").
 * Saving by hand while unlinked replaces both lists and calls `onSaved`; linking, refreshing, unlinking and typing a
 * list the linked page doesn't publish keep the editor open and call `onChanged`.
 */
export function ExposureEditor({
    instrument,
    onSaved,
    onChanged,
    onCancel,
}: {
    instrument: ExposureEditorInstrument;
    onSaved: (saved: InstrumentExposure) => void;
    onChanged?: (next: InstrumentExposure) => void;
    onCancel: () => void;
}) {
    const { t } = useTranslation();
    const loader = useCallback(() => instrumentsApi.exposure(instrument.id), [instrument.id]);
    const loaded = useLoad(loader);
    /** What the last link, refresh or unlink returned: newer than the loaded weights. */
    const [latest, setLatest] = useState<InstrumentExposure | null>(null);
    const exposure = latest ?? loaded.data;
    if (!exposure) {
        return loaded.error ? <ErrorAlert message={loaded.error} onRetry={loaded.reload} /> : <LoadingState />;
    }
    const changed = (next: InstrumentExposure) => {
        setLatest(next);
        onChanged?.(next);
    };
    // A new answer mounts the parts again: the form starts from the weights it carries, the age from now.
    const version = JSON.stringify([exposure.updatedAt, exposure.source, exposure.countriesOrigin, exposure.sectorsOrigin]);
    return (
        <Stack gap="lg">
            {exposure.source ? (
                <>
                    <LinkedSource key={version} name={instrument.name} exposure={exposure} onChanged={changed} />
                    <Divider />
                    <LinkedWeights
                        key={`weights:${version}`}
                        name={instrument.name}
                        exposure={exposure}
                        assetClass={instrument.assetClass}
                        onChanged={changed}
                        onClose={onCancel}
                    />
                </>
            ) : (
                <>
                    <LinkSource key={version} name={instrument.name} exposure={exposure} onChanged={changed} />
                    <Divider label={t('exposure.source.orManual')} labelPosition="center" />
                    <ExposureForm
                        key={`form:${version}`}
                        name={instrument.name}
                        assetClass={instrument.assetClass}
                        exposure={exposure}
                        onSaved={onSaved}
                        onLinkedMeanwhile={changed}
                        onCancel={onCancel}
                    />
                </>
            )}
        </Stack>
    );
}

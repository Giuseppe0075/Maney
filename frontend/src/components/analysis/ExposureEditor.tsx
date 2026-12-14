import { useCallback, useMemo, useState, type FormEvent } from 'react';
import { ActionIcon, Alert, Button, Group, Select, SimpleGrid, Stack, Text, TextInput, Title, type ComboboxItem, type OptionsFilter } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconAlertTriangle, IconPlus, IconX } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { ApiError, errorCode } from '../../api/client';
import { instrumentsApi } from '../../api/instruments';
import { useFormError } from '../../hooks/useApiError';
import { useLoad } from '../../hooks/useLoad';
import { SECTORS, type ExposureWeight, type InstrumentExposure } from '../../types/analysis';
import {
    fieldErrorEntry,
    MAX_EXPOSURE_ROWS,
    validateExposure,
    type ExposureRow,
    type ExposureRowError,
    type ExposureValidation,
} from '../../utils/analysis';
import { countryName, countryOptions, isCountryCode, matchesCountry } from '../../utils/countries';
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
}

function WeightList({ title, keyLabel, addLabel, rows, onChange, options, filter, validation, rowErrors, error }: ListProps) {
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
        </Stack>
    );
}

const initialRows = (weights: ExposureWeight[], toInput: (value: number) => string): ExposureRow[] =>
    weights.length > 0 ? weights.map((w, id) => ({ id, key: w.key, weight: toInput(w.weight) })) : [emptyRow(0)];

interface FormProps {
    name: string;
    exposure: InstrumentExposure;
    onSaved: (saved: InstrumentExposure) => void;
    onCancel: () => void;
}

function ExposureForm({ name, exposure, onSaved, onCancel }: FormProps) {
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
    const blocked = LISTS.some(list => validation[list].weights == null || validation[list].overTotal);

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
        const countries = validation.countries.weights;
        const sectors = validation.sectors.weights;
        if (blocked || !countries || !sectors) return;
        setBusy(true);
        setFormError(null);
        try {
            const saved = await instrumentsApi.saveExposure(exposure.instrumentId, {
                countries: countries.map(({ key, weight }) => ({ key, weight })),
                sectors: sectors.map(({ key, weight }) => ({ key, weight })),
            });
            notifications.show({ message: t('exposure.saved', { name }), color: 'teal' });
            onSaved(saved);
        } catch (err) {
            const result = toFormError(err);
            if (!result) return;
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
                    <Text size="xs" c="dimmed">
                        {exposure.updatedAt ? t('exposure.updated', { date: fmt.dateTime(exposure.updatedAt) }) : t('exposure.never')}
                    </Text>
                </Stack>
                <SimpleGrid cols={{ base: 1, sm: 2 }} spacing="lg" verticalSpacing="lg">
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
                    />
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

/**
 * Country and sector weights of one instrument, typed from its factsheet: two lists with a running total and the
 * remainder ("Altro"). Saving replaces both lists.
 */
export function ExposureEditor({
    instrument,
    onSaved,
    onCancel,
}: {
    instrument: { id: number; name: string };
    onSaved: (saved: InstrumentExposure) => void;
    onCancel: () => void;
}) {
    const loader = useCallback(() => instrumentsApi.exposure(instrument.id), [instrument.id]);
    const exposure = useLoad(loader);
    if (!exposure.data) {
        return exposure.error ? <ErrorAlert message={exposure.error} onRetry={exposure.reload} /> : <LoadingState />;
    }
    return <ExposureForm name={instrument.name} exposure={exposure.data} onSaved={onSaved} onCancel={onCancel} />;
}

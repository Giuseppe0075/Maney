import { useMemo, useState, type FormEvent } from 'react';
import {
    Alert,
    Autocomplete,
    Badge,
    Button,
    Group,
    NumberInput,
    SegmentedControl,
    Select,
    SimpleGrid,
    Stack,
    Switch,
    Table,
    TagsInput,
    Text,
    TextInput,
    Title,
} from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { bankMappingsApi } from '../../api/bankMappings';
import { errorCode } from '../../api/client';
import { useFormError } from '../../hooks/useApiError';
import type { BankMapping, BankMappingRequest, MappingSettings } from '../../types/bankImport';
import {
    COLUMN_ROLES,
    DATE_FORMATS,
    DELIMITERS,
    columnValues,
    distinctStates,
    guessSettings,
    headerNames,
    parseCsv,
    type ColumnRole,
} from '../../utils/csvPreview';

/** The field a mapping problem is about, by its code (the others are shown above the form). */
const MAPPING_ERROR_FIELDS: Record<string, string> = {
    MAPPING_INVALID_DATE_PATTERN: 'settings.dateFormat',
    DUPLICATE_NAME: 'name',
};

/** Data rows shown under the header. */
const PREVIEW_ROWS = 10;

const EMPTY: MappingSettings = {
    delimiter: ';',
    decimalSeparator: ',',
    dateFormat: 'dd/MM/yyyy',
    headerRow: 1,
    dateColumn: '',
    amountColumn: null,
    debitColumn: null,
    creditColumn: null,
    descriptionColumn: null,
    counterpartyColumn: null,
    currencyColumn: null,
    feeColumn: null,
    stateColumn: null,
    skipStates: null,
    keepStates: null,
    externalIdColumn: null,
    balanceColumn: null,
    invertSign: false,
};

type AmountMode = 'single' | 'split';
type StateMode = 'skip' | 'keep';

interface Props {
    /** The picked file's text, for the preview and the column names; null before a file is picked. */
    text: string | null;
    fileName: string | null;
    accountId: number | null;
    accountName: string | null;
    /** The saved mapping being edited; a new mapping otherwise. */
    mapping?: BankMapping;
    busy: boolean;
    onSaved: (mapping: BankMapping) => void;
    onCancel?: () => void;
}

const blankToNull = (value: string | null | undefined) => (value && value.trim() !== '' ? value.trim() : null);
const listOrNull = (values: string[] | null | undefined) => (values && values.length > 0 ? values : null);

/**
 * The column mapping of a GENERIC bank export: a preview of the file's first lines (read in the browser), a dropdown
 * per role, and the reading settings. Saved as a named mapping for the account and reused for its next files.
 */
export function MappingEditor({ text, fileName, accountId, accountName, mapping, busy, onSaved, onCancel }: Props) {
    const { t } = useTranslation();
    const toFormError = useFormError();
    const initial = useMemo(() => mapping?.settings ?? (text ? guessSettings(text) : EMPTY), [mapping, text]);
    const [settings, setSettings] = useState<MappingSettings>(initial);
    const [name, setName] = useState(
        mapping?.name ?? t('bankImport.mapping.defaultName', { name: accountName ?? fileName ?? 'CSV' }),
    );
    const [amountMode, setAmountMode] = useState<AmountMode>(
        initial.debitColumn || initial.creditColumn ? 'split' : 'single',
    );
    const [stateMode, setStateMode] = useState<StateMode>(
        (initial.keepStates ?? []).length > 0 ? 'keep' : 'skip',
    );
    const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
    const [formError, setFormError] = useState<string | null>(null);
    const [saving, setSaving] = useState(false);

    const set = <K extends keyof MappingSettings>(key: K, value: MappingSettings[K]) => {
        setSettings(s => ({ ...s, [key]: value }));
        setFieldErrors(e => {
            const field = `settings.${String(key)}`;
            if (!(field in e)) return e;
            const copy = { ...e };
            delete copy[field];
            return copy;
        });
    };

    const headerRow = settings.headerRow ?? 1;
    const records = useMemo(
        () => (text ? parseCsv(text, settings.delimiter || ',', headerRow + PREVIEW_ROWS) : []),
        [text, settings.delimiter, headerRow],
    );
    const allRecords = useMemo(
        () => (text && settings.stateColumn ? parseCsv(text, settings.delimiter || ',') : []),
        [text, settings.delimiter, settings.stateColumn],
    );
    const headers = useMemo(() => headerNames(records, headerRow), [records, headerRow]);
    const states = settings.stateColumn ? distinctStates(allRecords, headerRow, settings.stateColumn) : [];
    const sampleDate = settings.dateColumn ? columnValues(records, headerRow, settings.dateColumn).find(v => v !== '') : undefined;

    const roleOf = (header: string): ColumnRole | undefined =>
        COLUMN_ROLES.find(role => {
            const column = settings[role];
            return column != null && column.trim().toLowerCase() === header.trim().toLowerCase();
        });

    const columnField = (role: ColumnRole, required = false) => {
        const value = settings[role];
        const missing = value && headers.length > 0 && !headers.some(h => h.toLowerCase() === value.toLowerCase());
        const label = t(`bankImport.mapping.roles.${role}`);
        const error = fieldErrors[`settings.${role}`] ?? (missing ? t('bankImport.mapping.columnMissing') : undefined);
        if (headers.length === 0) {
            return (
                <TextInput
                    key={role}
                    label={label}
                    required={required}
                    value={value ?? ''}
                    onChange={e => set(role, e.currentTarget.value)}
                    error={error}
                />
            );
        }
        const data = value && !headers.includes(value) ? [...headers, value] : headers;
        return (
            <Select
                key={role}
                label={label}
                required={required}
                placeholder={required ? undefined : t('bankImport.mapping.notMapped')}
                data={data}
                value={value || null}
                onChange={next => set(role, next ?? (required ? '' : null))}
                clearable={!required}
                searchable
                error={error}
            />
        );
    };

    const validate = (): Record<string, string> => {
        const errors: Record<string, string> = {};
        if (!name.trim()) errors.name = t('bankImport.mapping.required');
        if (!settings.dateColumn.trim()) errors['settings.dateColumn'] = t('bankImport.mapping.required');
        if (amountMode === 'single' && !blankToNull(settings.amountColumn)) {
            errors['settings.amountColumn'] = t('bankImport.mapping.required');
        }
        if (amountMode === 'split' && !blankToNull(settings.debitColumn) && !blankToNull(settings.creditColumn)) {
            errors['settings.debitColumn'] = t('bankImport.mapping.debitOrCredit');
        }
        if (!settings.dateFormat.trim()) errors['settings.dateFormat'] = t('bankImport.mapping.required');
        return errors;
    };

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        setFormError(null);
        const errors = validate();
        setFieldErrors(errors);
        if (Object.keys(errors).length > 0) return;
        const clean: MappingSettings = {
            ...settings,
            dateFormat: settings.dateFormat.trim(),
            headerRow,
            dateColumn: settings.dateColumn.trim(),
            amountColumn: amountMode === 'single' ? blankToNull(settings.amountColumn) : null,
            debitColumn: amountMode === 'split' ? blankToNull(settings.debitColumn) : null,
            creditColumn: amountMode === 'split' ? blankToNull(settings.creditColumn) : null,
            descriptionColumn: blankToNull(settings.descriptionColumn),
            counterpartyColumn: blankToNull(settings.counterpartyColumn),
            currencyColumn: blankToNull(settings.currencyColumn),
            feeColumn: blankToNull(settings.feeColumn),
            stateColumn: blankToNull(settings.stateColumn),
            skipStates: settings.stateColumn && stateMode === 'skip' ? listOrNull(settings.skipStates) : null,
            keepStates: settings.stateColumn && stateMode === 'keep' ? listOrNull(settings.keepStates) : null,
            externalIdColumn: blankToNull(settings.externalIdColumn),
            balanceColumn: blankToNull(settings.balanceColumn),
            invertSign: settings.invertSign ?? false,
        };
        const body: BankMappingRequest = {
            name: name.trim(),
            accountId: mapping ? (mapping.accountId ?? accountId) : accountId,
            preset: 'GENERIC',
            settings: clean,
        };
        setSaving(true);
        try {
            const saved = mapping ? await bankMappingsApi.update(mapping.id, body) : await bankMappingsApi.create(body);
            onSaved(saved);
        } catch (err) {
            const result = toFormError(err);
            if (!result) return;
            const fields = { ...result.fieldErrors };
            // Problems about one setting go on its field.
            const field = MAPPING_ERROR_FIELDS[errorCode(err) ?? ''];
            if (field) fields[field] = result.message;
            setFieldErrors(fields);
            const shownOnFields = Object.keys(fields).length > 0;
            setFormError(shownOnFields ? t('errors.checkFields') : result.message);
        } finally {
            setSaving(false);
        }
    };

    const preamble = records.slice(0, headerRow - 1);
    const header = records[headerRow - 1] ?? [];
    const dataRows = records.slice(headerRow, headerRow + PREVIEW_ROWS);
    const width = Math.max(header.length, ...dataRows.map(r => r.length), 0);

    return (
        <form onSubmit={submit} noValidate>
            <Stack gap="md" mt="xs">
                <Title order={3} size="h5">
                    {mapping ? t('bankImport.mapping.editTitle', { name: mapping.name }) : t('bankImport.mapping.newTitle')}
                </Title>
                <Text size="sm" c="dimmed">
                    {t('bankImport.mapping.help')}
                </Text>

                {text ? (
                    <Stack gap={4}>
                        <Text size="sm" fw={600}>
                            {t('bankImport.mapping.preview', { count: dataRows.length })}
                        </Text>
                        <Table.ScrollContainer minWidth={Math.max(width * 120, 320)} maw="100%">
                            <Table withTableBorder withColumnBorders fz="xs" verticalSpacing={4} horizontalSpacing={6}>
                                <Table.Thead>
                                    {preamble.map((r, i) => (
                                        <Table.Tr key={`p${i}`} c="dimmed">
                                            {Array.from({ length: width }, (_, c) => (
                                                <Table.Td key={c}>{r[c] ?? ''}</Table.Td>
                                            ))}
                                        </Table.Tr>
                                    ))}
                                    <Table.Tr>
                                        {Array.from({ length: width }, (_, c) => {
                                            const role = header[c] ? roleOf(header[c]) : undefined;
                                            return (
                                                <Table.Th key={c} style={{ verticalAlign: 'bottom' }}>
                                                    {role && (
                                                        <Badge size="xs" variant="light" display="block" mb={2}>
                                                            {t(`bankImport.mapping.roles.${role}`)}
                                                        </Badge>
                                                    )}
                                                    {header[c] ?? ''}
                                                </Table.Th>
                                            );
                                        })}
                                    </Table.Tr>
                                </Table.Thead>
                                <Table.Tbody>
                                    {dataRows.map((r, i) => (
                                        <Table.Tr key={i}>
                                            {Array.from({ length: width }, (_, c) => (
                                                <Table.Td key={c} style={{ whiteSpace: 'nowrap' }}>
                                                    {r[c] ?? ''}
                                                </Table.Td>
                                            ))}
                                        </Table.Tr>
                                    ))}
                                </Table.Tbody>
                            </Table>
                        </Table.ScrollContainer>
                        {headers.length < 2 && (
                            <Alert color="yellow" variant="light">
                                {t('bankImport.mapping.oneColumn')}
                            </Alert>
                        )}
                    </Stack>
                ) : (
                    <Alert color="blue" variant="light">
                        {t('bankImport.mapping.noFile')}
                    </Alert>
                )}

                <SimpleGrid cols={{ base: 1, xs: 2, md: 4 }} spacing="sm">
                    <Select
                        label={t('bankImport.mapping.delimiter')}
                        data={DELIMITERS.map(d => ({ value: d, label: t(`bankImport.mapping.delimiters.${delimiterKey(d)}`) }))}
                        value={settings.delimiter}
                        onChange={value => value && set('delimiter', value)}
                        allowDeselect={false}
                        error={fieldErrors['settings.delimiter']}
                    />
                    <NumberInput
                        label={t('bankImport.mapping.headerRow')}
                        description={t('bankImport.mapping.headerRowHint')}
                        min={1}
                        max={1000}
                        allowDecimal={false}
                        allowNegative={false}
                        value={headerRow}
                        onChange={value => set('headerRow', typeof value === 'number' && value >= 1 ? value : 1)}
                        error={fieldErrors['settings.headerRow']}
                    />
                    <Autocomplete
                        label={t('bankImport.mapping.dateFormat')}
                        description={sampleDate ? t('bankImport.mapping.sample', { value: sampleDate }) : t('bankImport.mapping.dateFormatHint')}
                        data={DATE_FORMATS}
                        value={settings.dateFormat}
                        onChange={value => set('dateFormat', value)}
                        required
                        error={fieldErrors['settings.dateFormat']}
                    />
                    <Stack gap={4}>
                        <Text size="sm" fw={500}>
                            {t('bankImport.mapping.decimal')}
                        </Text>
                        <SegmentedControl
                            fullWidth
                            value={settings.decimalSeparator}
                            onChange={value => set('decimalSeparator', value === '.' ? '.' : ',')}
                            data={[
                                { value: ',', label: t('bankImport.mapping.decimalComma') },
                                { value: '.', label: t('bankImport.mapping.decimalPoint') },
                            ]}
                        />
                    </Stack>
                </SimpleGrid>

                <Stack gap="xs">
                    <Text size="sm" fw={600}>
                        {t('bankImport.mapping.columns')}
                    </Text>
                    <SegmentedControl
                        value={amountMode}
                        onChange={value => setAmountMode(value === 'split' ? 'split' : 'single')}
                        data={[
                            { value: 'single', label: t('bankImport.mapping.amountSingle') },
                            { value: 'split', label: t('bankImport.mapping.amountSplit') },
                        ]}
                        style={{ alignSelf: 'flex-start' }}
                    />
                    <SimpleGrid cols={{ base: 1, xs: 2, md: 3 }} spacing="sm">
                        {columnField('dateColumn', true)}
                        {amountMode === 'single' ? columnField('amountColumn', true) : columnField('debitColumn')}
                        {amountMode === 'split' && columnField('creditColumn')}
                        {columnField('descriptionColumn')}
                        {columnField('counterpartyColumn')}
                        {columnField('currencyColumn')}
                        {columnField('feeColumn')}
                        {columnField('balanceColumn')}
                        {columnField('externalIdColumn')}
                        {columnField('stateColumn')}
                    </SimpleGrid>
                    {settings.stateColumn && (
                        <Stack gap={4}>
                            <SegmentedControl
                                size="xs"
                                value={stateMode}
                                onChange={value => setStateMode(value === 'keep' ? 'keep' : 'skip')}
                                data={[
                                    { value: 'skip', label: t('bankImport.mapping.skipStates') },
                                    { value: 'keep', label: t('bankImport.mapping.keepStates') },
                                ]}
                                style={{ alignSelf: 'flex-start' }}
                            />
                            <TagsInput
                                aria-label={stateMode === 'skip' ? t('bankImport.mapping.skipStates') : t('bankImport.mapping.keepStates')}
                                description={t('bankImport.mapping.statesHint')}
                                data={states}
                                value={(stateMode === 'skip' ? settings.skipStates : settings.keepStates) ?? []}
                                onChange={values =>
                                    set(stateMode === 'skip' ? 'skipStates' : 'keepStates', values.map(v => v.trim().toUpperCase()))
                                }
                                maxTags={20}
                                clearable
                            />
                        </Stack>
                    )}
                    <Switch
                        label={t('bankImport.mapping.invertSign')}
                        description={t('bankImport.mapping.invertSignHint')}
                        checked={settings.invertSign ?? false}
                        onChange={e => set('invertSign', e.currentTarget.checked)}
                    />
                </Stack>

                <TextInput
                    label={t('bankImport.mapping.name')}
                    description={t('bankImport.mapping.nameHint')}
                    required
                    maxLength={100}
                    value={name}
                    onChange={e => setName(e.currentTarget.value)}
                    error={fieldErrors.name}
                />

                {formError && (
                    <Alert color="red" variant="light">
                        {formError}
                    </Alert>
                )}
                <Group justify="flex-end">
                    {onCancel && (
                        <Button variant="default" onClick={onCancel} disabled={saving || busy}>
                            {t('common.cancel')}
                        </Button>
                    )}
                    <Button type="submit" loading={saving || busy}>
                        {text ? t('bankImport.mapping.saveAndUpload') : t('bankImport.mapping.save')}
                    </Button>
                </Group>
            </Stack>
        </form>
    );
}

const delimiterKey = (d: string) => (d === ',' ? 'comma' : d === ';' ? 'semicolon' : d === '\t' ? 'tab' : 'pipe');

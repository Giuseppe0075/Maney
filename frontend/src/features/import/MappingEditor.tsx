import { useMemo, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { bankMappingsApi } from '../../api/bankMappings';
import { errorCode } from '../../api/client';
import { useFormError } from '../../data/useApiError';
import type { BankMapping, BankMappingRequest, MappingSettings } from '../../types/bankImport';
import { COLUMN_ROLES, DATE_FORMATS, DELIMITERS, columnValues, distinctStates, guessSettings, headerNames, parseCsv, type ColumnRole } from '../../utils/csvPreview';
import { Button } from '../../ui/Button';
import { cx } from '../../ui/cx';
import { ComboField, SelectField, SwitchField, TagsField, TextField } from '../../ui/Field';
import { Segmented } from '../../ui/Segmented';
import { Note } from '../../ui/States';

/** The field a mapping problem is about, by its code (the others are shown above the form). */
const MAPPING_ERROR_FIELDS: Record<string, string> = {
    MAPPING_INVALID_DATE_PATTERN: 'settings.dateFormat',
    DUPLICATE_NAME: 'name',
};
const PREVIEW_ROWS = 6;
const MAX_HEADER_ROW = 1000;
const MAX_STATES = 20;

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

interface Props {
    /** The picked file's text, for the preview and the column names; null before a file is picked. */
    text: string | null;
    fileName: string | null;
    accountId: number | null;
    accountName: string | null;
    /** The saved mapping being edited; a new mapping otherwise. */
    mapping?: BankMapping;
    onSaved: (mapping: BankMapping) => void;
}

const blankToNull = (value: string | null | undefined) => (value && value.trim() !== '' ? value.trim() : null);
const listOrNull = (values: string[] | null | undefined) => (values && values.length > 0 ? values : null);
const delimiterKey = (d: string) => (d === ',' ? 'comma' : d === ';' ? 'semicolon' : d === '\t' ? 'tab' : 'pipe');

/**
 * Which column holds what, for a bank Maney doesn't know: the first lines of the file (read in the browser) with the
 * role of each column over it, and the choices below. Saved with a name and reused for the account's next files.
 */
export function MappingEditor({ text, fileName, accountId, accountName, mapping, onSaved }: Props) {
    const { t } = useTranslation();
    const toFormError = useFormError();
    const initial = useMemo(() => mapping?.settings ?? (text ? guessSettings(text) : EMPTY), [mapping, text]);
    const [settings, setSettings] = useState<MappingSettings>(initial);
    const [name, setName] = useState(mapping?.name ?? t('bankImport.mapping.defaultName', { name: accountName ?? fileName ?? 'CSV' }));
    const [amountMode, setAmountMode] = useState<'single' | 'split'>(initial.debitColumn || initial.creditColumn ? 'split' : 'single');
    const [stateMode, setStateMode] = useState<'skip' | 'keep'>((initial.keepStates ?? []).length > 0 ? 'keep' : 'skip');
    const [errors, setErrors] = useState<Record<string, string>>({});
    const [formError, setFormError] = useState<string | null>(null);
    const [saving, setSaving] = useState(false);

    const set = <K extends keyof MappingSettings>(key: K, value: MappingSettings[K]) => {
        setSettings(s => ({ ...s, [key]: value }));
        setErrors(e => Object.fromEntries(Object.entries(e).filter(([field]) => field !== `settings.${String(key)}`)));
    };

    const headerRow = settings.headerRow ?? 1;
    const records = useMemo(() => (text ? parseCsv(text, settings.delimiter || ',', headerRow + PREVIEW_ROWS) : []), [text, settings.delimiter, headerRow]);
    const allRecords = useMemo(() => (text && settings.stateColumn ? parseCsv(text, settings.delimiter || ',') : []), [text, settings.delimiter, settings.stateColumn]);
    const headers = useMemo(() => headerNames(records, headerRow), [records, headerRow]);
    const states = settings.stateColumn ? distinctStates(allRecords, headerRow, settings.stateColumn) : [];
    const sampleDate = settings.dateColumn ? columnValues(records, headerRow, settings.dateColumn).find(v => v !== '') : undefined;

    const roleOf = (header: string): ColumnRole | undefined => COLUMN_ROLES.find(role => settings[role]?.trim().toLowerCase() === header.trim().toLowerCase());

    const columnField = (role: ColumnRole, required = false) => {
        const value = settings[role];
        const missing = value && headers.length > 0 && !headers.some(h => h.toLowerCase() === value.toLowerCase());
        const error = errors[`settings.${role}`] ?? (missing ? t('bankImport.mapping.columnMissing') : undefined);
        const label = t(`bankImport.mapping.roles.${role}`);
        if (headers.length === 0) return <TextField key={role} label={label} value={value ?? ''} onChange={next => set(role, next)} error={error} />;
        const names = [...new Set(value && !headers.includes(value) ? [...headers, value] : headers)].filter(Boolean);
        return (
            <ComboField
                key={role}
                label={label}
                placeholder={required ? undefined : t('bankImport.mapping.notMapped')}
                options={names.map(h => ({ value: h, label: h }))}
                value={value || null}
                onChange={next => set(role, next ?? (role === 'dateColumn' ? '' : null))}
                clearable={!required}
                error={error}
            />
        );
    };

    const validate = (): Record<string, string> => {
        const found: Record<string, string> = {};
        const required = t('bankImport.mapping.required');
        if (!name.trim()) found.name = required;
        if (!settings.dateColumn.trim()) found['settings.dateColumn'] = required;
        if (amountMode === 'single' && !blankToNull(settings.amountColumn)) found['settings.amountColumn'] = required;
        if (amountMode === 'split' && !blankToNull(settings.debitColumn) && !blankToNull(settings.creditColumn)) found['settings.debitColumn'] = t('bankImport.mapping.debitOrCredit');
        if (!settings.dateFormat.trim()) found['settings.dateFormat'] = required;
        return found;
    };

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        setFormError(null);
        const found = validate();
        setErrors(found);
        if (Object.keys(found).length > 0) return;
        const single = amountMode === 'single';
        const body: BankMappingRequest = {
            name: name.trim(),
            accountId: mapping ? (mapping.accountId ?? accountId) : accountId,
            preset: 'GENERIC',
            settings: {
                ...settings,
                dateFormat: settings.dateFormat.trim(),
                headerRow,
                dateColumn: settings.dateColumn.trim(),
                amountColumn: single ? blankToNull(settings.amountColumn) : null,
                debitColumn: single ? null : blankToNull(settings.debitColumn),
                creditColumn: single ? null : blankToNull(settings.creditColumn),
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
            },
        };
        setSaving(true);
        try {
            onSaved(mapping ? await bankMappingsApi.update(mapping.id, body) : await bankMappingsApi.create(body));
        } catch (err) {
            const result = toFormError(err);
            if (!result) return;
            const fields = { ...result.fieldErrors };
            const field = MAPPING_ERROR_FIELDS[errorCode(err) ?? ''];
            if (field) fields[field] = result.message;
            setErrors(fields);
            setFormError(Object.keys(fields).length > 0 ? t('errors.checkFields') : result.message);
        } finally {
            setSaving(false);
        }
    };

    const header = records[headerRow - 1] ?? [];
    const dataRows = records.slice(headerRow, headerRow + PREVIEW_ROWS);
    const columns = Array.from({ length: Math.max(header.length, ...dataRows.map(r => r.length), 0) }, (_, i) => i);

    return (
        <form onSubmit={submit} noValidate className="grid gap-6">
            <p className="text-sm text-ink-2">{t('bankImport.mapping.help')}</p>
            {text ? (
                <div>
                    <p className="mb-2 text-sm font-semibold">{t('bankImport.mapping.preview', { count: dataRows.length })}</p>
                    <div className="overflow-x-auto rounded-2xl bg-fill" tabIndex={0} role="region" aria-label={t('bankImport.mapping.preview', { count: dataRows.length })}>
                        <table className="w-max min-w-full text-[0.8125rem]">
                            <thead>
                                <tr>
                                    {columns.map(c => {
                                        const role = header[c] ? roleOf(header[c]) : undefined;
                                        return (
                                            <th key={c} className={cx('px-3 py-2 text-left align-bottom font-semibold', role && 'bg-fill-2')}>
                                                <span className={cx('block text-xs', role ? 'text-ink' : 'text-ink-2')}>{role ? `↓ ${t(`bankImport.mapping.roles.${role}`)}` : ' '}</span>
                                                {header[c] ?? ''}
                                            </th>
                                        );
                                    })}
                                </tr>
                            </thead>
                            <tbody>
                                {dataRows.map((row, i) => (
                                    <tr key={i} className="border-t border-line">
                                        {columns.map(c => (
                                            <td key={c} className={cx('max-w-60 truncate px-3 py-1.5', header[c] && roleOf(header[c]) ? 'bg-fill-2' : 'text-ink-2')}>
                                                {row[c] ?? ''}
                                            </td>
                                        ))}
                                    </tr>
                                ))}
                            </tbody>
                        </table>
                    </div>
                    {headers.length < 2 && <Note kind="warn" className="mt-3">{t('bankImport.mapping.oneColumn')}</Note>}
                </div>
            ) : (
                <Note>{t('bankImport.mapping.noFile')}</Note>
            )}

            <fieldset className="grid gap-4 sm:grid-cols-2">
                <legend className="title mb-3 text-lg">{t('manage.import.columns')}</legend>
                <div className="sm:col-span-2">
                    <Segmented
                        label={t('bankImport.mapping.columns')}
                        value={amountMode}
                        onChange={setAmountMode}
                        options={[
                            { value: 'single', label: t('bankImport.mapping.amountSingle') },
                            { value: 'split', label: t('bankImport.mapping.amountSplit') },
                        ]}
                    />
                </div>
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
                {settings.stateColumn && (
                    <div className="grid gap-3 sm:col-span-2">
                        <Segmented
                            size="sm"
                            label={t('bankImport.mapping.roles.stateColumn')}
                            value={stateMode}
                            onChange={setStateMode}
                            options={[
                                { value: 'skip', label: t('bankImport.mapping.skipStates') },
                                { value: 'keep', label: t('bankImport.mapping.keepStates') },
                            ]}
                        />
                        <TagsField
                            quiet
                            label={t(stateMode === 'skip' ? 'bankImport.mapping.skipStates' : 'bankImport.mapping.keepStates')}
                            hint={t('bankImport.mapping.statesHint')}
                            suggestions={states}
                            value={(stateMode === 'skip' ? settings.skipStates : settings.keepStates) ?? []}
                            onChange={values => set(stateMode === 'skip' ? 'skipStates' : 'keepStates', values.map(v => v.trim().toUpperCase()).slice(0, MAX_STATES))}
                        />
                    </div>
                )}
            </fieldset>

            <fieldset className="grid items-start gap-4 sm:grid-cols-2">
                <legend className="title mb-3 text-lg">{t('manage.import.reading')}</legend>
                <SelectField
                    label={t('bankImport.mapping.delimiter')}
                    options={DELIMITERS.map(d => ({ value: d, label: t(`bankImport.mapping.delimiters.${delimiterKey(d)}`) }))}
                    value={settings.delimiter}
                    onChange={value => set('delimiter', value)}
                    error={errors['settings.delimiter']}
                />
                <TextField
                    label={t('bankImport.mapping.headerRow')}
                    hint={t('bankImport.mapping.headerRowHint')}
                    type="number"
                    min={1}
                    max={MAX_HEADER_ROW}
                    value={String(headerRow)}
                    onChange={value => set('headerRow', Math.min(MAX_HEADER_ROW, Math.max(1, Math.trunc(Number(value)) || 1)))}
                    error={errors['settings.headerRow']}
                />
                <TextField
                    label={t('bankImport.mapping.dateFormat')}
                    hint={sampleDate ? t('bankImport.mapping.sample', { value: sampleDate }) : t('bankImport.mapping.dateFormatHint')}
                    list="date-formats"
                    value={settings.dateFormat}
                    onChange={value => set('dateFormat', value)}
                    error={errors['settings.dateFormat']}
                />
                <datalist id="date-formats">
                    {DATE_FORMATS.map(format => (
                        <option key={format} value={format} />
                    ))}
                </datalist>
                <SelectField
                    label={t('bankImport.mapping.decimal')}
                    options={[
                        { value: ',', label: t('bankImport.mapping.decimalComma') },
                        { value: '.', label: t('bankImport.mapping.decimalPoint') },
                    ]}
                    value={settings.decimalSeparator}
                    onChange={value => set('decimalSeparator', value === '.' ? '.' : ',')}
                />
                <div className="sm:col-span-2">
                    <SwitchField label={t('bankImport.mapping.invertSign')} hint={t('bankImport.mapping.invertSignHint')} checked={settings.invertSign ?? false} onChange={value => set('invertSign', value)} />
                </div>
            </fieldset>

            <TextField label={t('bankImport.mapping.name')} hint={t('bankImport.mapping.nameHint')} maxLength={100} value={name} onChange={setName} error={errors.name} />
            {formError && <Note kind="error">{formError}</Note>}
            <Button type="submit" variant="solid" size="lg" busy={saving}>
                {t(text ? 'bankImport.mapping.saveAndUpload' : 'bankImport.mapping.save')}
            </Button>
        </form>
    );
}

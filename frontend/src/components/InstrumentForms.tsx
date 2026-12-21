import { useState, type FormEvent } from 'react';
import { Alert, Button, Group, Radio, Select, Stack, Text, TextInput } from '@mantine/core';
import type { TFunction } from 'i18next';
import { useTranslation } from 'react-i18next';
import { ApiError, errorCode } from '../api/client';
import { instrumentsApi } from '../api/instruments';
import { useFormError } from '../hooks/useApiError';
import type { Instrument, TaxTreatment, TickerMatch } from '../types/investments';
import { PERCENT_DECIMALS, useFormat } from '../utils/format';
import { DEFAULT_TAX_PERCENT, TAX_TREATMENTS, addInstrumentRequest, instrumentQuery, parseTaxRate, taxRatePercent } from '../utils/instruments';

/** The rate field's value, or its error to show; null when it can't be sent. */
function useTaxRateField(initialPercent: number) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [text, setText] = useState(() => fmt.toInput(initialPercent));
    const [error, setError] = useState<string | null>(null);
    /** The fraction to send, or null after showing why it can't be sent. */
    const validate = (): number | null => {
        const parsed = parseTaxRate(text, fmt.locale);
        if ('error' in parsed) {
            setError(
                parsed.error === 'tooManyDecimals' ? t('errors.tooManyDecimals', { count: PERCENT_DECIMALS }) : t('instruments.form.taxInvalid'),
            );
            return null;
        }
        setError(null);
        return parsed.rate;
    };
    const input = (
        <TextInput
            label={t('instruments.form.tax')}
            inputMode="decimal"
            autoComplete="off"
            value={text}
            onChange={e => {
                setText(e.currentTarget.value);
                setError(null);
            }}
            required
            error={error}
            rightSection={
                <Text c="dimmed" size="sm">
                    %
                </Text>
            }
        />
    );
    return { input, validate, setError };
}

function FormButtons({ busy, onCancel, submitLabel }: { busy: boolean; onCancel: () => void; submitLabel?: string }) {
    const { t } = useTranslation();
    return (
        <Group justify="flex-end">
            <Button variant="default" onClick={onCancel} disabled={busy}>
                {t('common.cancel')}
            </Button>
            <Button type="submit" loading={busy}>
                {submitLabel ?? t('common.save')}
            </Button>
        </Group>
    );
}

const treatmentOptions = (t: TFunction) =>
    TAX_TREATMENTS.map(value => ({ value, label: t(`instruments.taxTreatments.${value}`) }));

/**
 * Adds a shared instrument to the user's list by ticker or ISIN; the server finds name, listing, prices and breakdowns. A
 * ticker is looked up first: one match is added straight away, several are listed to pick from. The user sets only their
 * tax rate and, optionally, the tax treatment (left empty, the server picks it from the product type).
 */
export function AddInstrumentForm({ onAdded, onCancel }: { onAdded: (instrument: Instrument) => void; onCancel: () => void }) {
    const { t } = useTranslation();
    const toFormError = useFormError();
    const [isin, setIsin] = useState('');
    const [isinMessage, setIsinMessage] = useState<string | null>(null);
    /** The matches of the ticker in the field, when it has several, and the one picked. */
    const [matches, setMatches] = useState<{ ticker: string; list: TickerMatch[] } | null>(null);
    const [picked, setPicked] = useState<string | null>(null);
    const rate = useTaxRateField(DEFAULT_TAX_PERCENT);
    const [treatment, setTreatment] = useState<TaxTreatment | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);

    const queryText = (problem: 'required' | 'format' | 'checkDigit') => {
        if (problem === 'required') return t('instruments.form.isinRequired');
        if (problem === 'checkDigit') return t('instruments.form.isinCheckDigit');
        return t('instruments.form.queryFormat');
    };

    /** The ISIN to add: typed, picked among a ticker's matches, or the ticker's only match; null after saying why not. */
    const isinToAdd = async (query: ReturnType<typeof instrumentQuery>): Promise<string | null> => {
        if ('isin' in query) return query.isin;
        if (!('ticker' in query)) return null;
        if (matches?.ticker === query.ticker && picked) return picked;
        const list = await instrumentsApi.searchTicker(query.ticker);
        if (list.length === 0) {
            setIsinMessage(t('instruments.form.noTicker', { ticker: query.ticker }));
            return null;
        }
        if (list.length === 1) return list[0].isin;
        setMatches({ ticker: query.ticker, list });
        setPicked(list.find(m => !m.inList)?.isin ?? null);
        return null;
    };

    const submit = async (e: FormEvent) => {
        e.preventDefault();
        if (busy) return;
        setError(null);
        const query = instrumentQuery(isin);
        setIsinMessage('error' in query ? queryText(query.error) : null);
        const taxRate = rate.validate();
        if ('error' in query || taxRate == null) return;
        setBusy(true);
        try {
            const chosen = await isinToAdd(query);
            if (chosen == null) return;
            onAdded(await instrumentsApi.add(addInstrumentRequest(chosen, taxRate, treatment)));
        } catch (err) {
            const code = errorCode(err);
            if (code === 'DUPLICATE_ISIN' || code === 'INSTRUMENT_NOT_FOUND') {
                setIsinMessage(t(`errors.codes.${code}`));
                return;
            }
            // Sources unreachable, also when the server answers 503 without a code.
            if (code === 'MARKET_DATA_UNAVAILABLE' || (err instanceof ApiError && err.status === 503 && code == null)) {
                setError(t('errors.codes.MARKET_DATA_UNAVAILABLE'));
                return;
            }
            const result = toFormError(err);
            if (!result) return;
            const { isin: isinField, taxRate: rateField, ...others } = result.fieldErrors;
            if (isinField) setIsinMessage(isinField);
            if (rateField) rate.setError(rateField);
            const unplaced = Object.values(others);
            if (unplaced.length > 0) setError(`${result.message} (${unplaced.join('; ')})`);
            else if (!isinField && !rateField) setError(result.message);
        } finally {
            setBusy(false);
        }
    };

    return (
        <form onSubmit={submit} noValidate>
            <Stack gap="sm">
                <TextInput
                    label={t('instruments.form.isin')}
                    description={t('instruments.form.queryHint')}
                    placeholder="AAPL"
                    value={isin}
                    onChange={e => {
                        setIsin(e.currentTarget.value);
                        setIsinMessage(null);
                        setMatches(null);
                        setPicked(null);
                    }}
                    autoComplete="off"
                    spellCheck={false}
                    autoCapitalize="characters"
                    maxLength={20}
                    required
                    data-autofocus
                    error={isinMessage}
                    styles={{ input: { textTransform: 'uppercase' } }}
                />
                {matches && (
                    <Radio.Group label={t('instruments.form.pick')} value={picked} onChange={setPicked}>
                        <Stack gap="xs" mt="xs">
                            {matches.list.map(match => (
                                <Radio
                                    key={match.isin}
                                    value={match.isin}
                                    disabled={match.inList}
                                    label={match.name}
                                    description={[match.ticker, t(`instruments.form.kinds.${match.kind}`), match.isin, match.inList ? t('instruments.form.inList') : null]
                                        .filter(Boolean)
                                        .join(' · ')}
                                />
                            ))}
                        </Stack>
                    </Radio.Group>
                )}
                {rate.input}
                <Select
                    label={t('instruments.form.taxTreatment')}
                    placeholder={t('instruments.form.taxTreatmentPlaceholder')}
                    description={treatment ? t(`instruments.taxTreatmentHelp.${treatment}`) : t('instruments.form.taxTreatmentAuto')}
                    data={treatmentOptions(t)}
                    value={treatment}
                    onChange={value => setTreatment(value as TaxTreatment | null)}
                    clearable
                />
                {error && (
                    <Alert color="red" variant="light">
                        {error}
                    </Alert>
                )}
                <FormButtons busy={busy} onCancel={onCancel} submitLabel={t('instruments.form.add')} />
            </Stack>
        </form>
    );
}

/** The user's own tax settings for one of their instruments: rate and treatment, both required. */
export function InstrumentTaxForm({
    instrument,
    onSaved,
    onCancel,
}: {
    instrument: Instrument;
    onSaved: (instrument: Instrument) => void;
    onCancel: () => void;
}) {
    const { t } = useTranslation();
    const toFormError = useFormError();
    const rate = useTaxRateField(taxRatePercent(instrument.taxRate));
    const [treatment, setTreatment] = useState<TaxTreatment>(instrument.taxTreatment);
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);

    const submit = async (e: FormEvent) => {
        e.preventDefault();
        if (busy) return;
        setError(null);
        const taxRate = rate.validate();
        if (taxRate == null) return;
        setBusy(true);
        try {
            onSaved(await instrumentsApi.updateSettings(instrument.id, { taxRate, taxTreatment: treatment }));
        } catch (err) {
            const result = toFormError(err);
            if (!result) return;
            const { taxRate: rateField, ...others } = result.fieldErrors;
            if (rateField) rate.setError(rateField);
            const unplaced = Object.values(others);
            if (unplaced.length > 0) setError(`${result.message} (${unplaced.join('; ')})`);
            else if (!rateField) setError(result.message);
        } finally {
            setBusy(false);
        }
    };

    return (
        <form onSubmit={submit} noValidate>
            <Stack gap="sm">
                {rate.input}
                <Select
                    label={t('instruments.form.taxTreatment')}
                    description={t(`instruments.taxTreatmentHelp.${treatment}`)}
                    data={treatmentOptions(t)}
                    value={treatment}
                    onChange={value => value && setTreatment(value as TaxTreatment)}
                    allowDeselect={false}
                    required
                />
                {error && (
                    <Alert color="red" variant="light">
                        {error}
                    </Alert>
                )}
                <FormButtons busy={busy} onCancel={onCancel} />
            </Stack>
        </form>
    );
}

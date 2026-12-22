import { useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { ApiError, errorCode } from '../../api/client';
import { instrumentsApi } from '../../api/instruments';
import { useChanged } from '../../data/queries';
import { useFormError } from '../../data/useApiError';
import type { Instrument, TaxTreatment, TickerMatch } from '../../types/investments';
import { DEFAULT_TAX_PERCENT, TAX_TREATMENTS, addInstrumentRequest, instrumentQuery } from '../../utils/instruments';
import { Button } from '../../ui/Button';
import { cx } from '../../ui/cx';
import { SelectField, TextField } from '../../ui/Field';
import { Note } from '../../ui/States';
import { toast } from '../../ui/toast';
import { useTaxRate } from './useTaxRate';

const AUTO = 'auto';

/**
 * Adds an instrument by ticker or ISIN; the server finds the rest. A ticker is looked up first: its only match is added
 * straight away, several are listed to choose from.
 */
export function AddInstrument({ onAdded }: { onAdded: (instrument: Instrument) => void }) {
    const { t } = useTranslation();
    const changed = useChanged();
    const toFormError = useFormError();
    const [text, setText] = useState('');
    const [textError, setTextError] = useState<string>();
    const [matches, setMatches] = useState<{ ticker: string; list: TickerMatch[] } | null>(null);
    const [picked, setPicked] = useState<string | null>(null);
    const rate = useTaxRate(DEFAULT_TAX_PERCENT);
    const [treatment, setTreatment] = useState<TaxTreatment | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);

    /** The ISIN to add, or null after saying why there is none yet. */
    const resolve = async (query: ReturnType<typeof instrumentQuery>): Promise<string | null> => {
        if ('isin' in query) return query.isin;
        if (!('ticker' in query)) return null;
        if (matches?.ticker === query.ticker && picked) return picked;
        const list = await instrumentsApi.searchTicker(query.ticker);
        if (list.length === 0) {
            setTextError(t('instruments.form.noTicker', { ticker: query.ticker }));
            return null;
        }
        if (list.length === 1) return list[0].isin;
        setMatches({ ticker: query.ticker, list });
        setPicked(list.find(match => !match.inList)?.isin ?? null);
        return null;
    };

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        if (busy) return;
        setError(null);
        const query = instrumentQuery(text);
        if ('error' in query) {
            setTextError(t(({ required: 'instruments.form.isinRequired', checkDigit: 'instruments.form.isinCheckDigit', format: 'instruments.form.queryFormat' } as const)[query.error]));
        } else setTextError(undefined);
        const taxRate = rate.read();
        if ('error' in query || taxRate == null) return;
        setBusy(true);
        try {
            const isin = await resolve(query);
            if (isin == null) return;
            const added = await instrumentsApi.add(addInstrumentRequest(isin, taxRate, treatment));
            void changed();
            toast({ message: t('instruments.added', { name: added.name || added.isin }) });
            onAdded(added);
        } catch (err) {
            const code = errorCode(err);
            if (code === 'DUPLICATE_ISIN' || code === 'INSTRUMENT_NOT_FOUND') {
                setTextError(t(`errors.codes.${code}`));
                return;
            }
            // The sources can't be reached: also when the answer is a 503 without a code.
            if (code === 'MARKET_DATA_UNAVAILABLE' || (err instanceof ApiError && err.status === 503 && code == null)) {
                setError(t('errors.codes.MARKET_DATA_UNAVAILABLE'));
                return;
            }
            const result = toFormError(err);
            if (!result) return;
            const { isin: onIsin, taxRate: onRate, ...others } = result.fieldErrors;
            if (onIsin) setTextError(onIsin);
            if (onRate) rate.setError(onRate);
            const rest = Object.values(others);
            if (rest.length > 0 || (!onIsin && !onRate)) setError([result.message, ...rest].join(' '));
        } finally {
            setBusy(false);
        }
    };

    return (
        <form onSubmit={submit} noValidate className="grid gap-5">
            <TextField
                label={t('instruments.form.isin')}
                hint={t('instruments.form.queryHint')}
                placeholder="AAPL"
                autoComplete="off"
                spellCheck={false}
                autoCapitalize="characters"
                maxLength={20}
                autoFocus
                value={text}
                error={textError}
                onChange={value => {
                    setText(value.toUpperCase());
                    setTextError(undefined);
                    setMatches(null);
                    setPicked(null);
                }}
            />
            {matches && (
                <fieldset>
                    <legend className="mb-2 text-sm font-semibold">{t('instruments.form.pick')}</legend>
                    <div className="grid gap-2">
                        {matches.list.map(match => (
                            <label key={match.isin} className={cx('flex cursor-pointer items-center gap-3 rounded-2xl bg-fill px-4 py-3', picked === match.isin && 'outline-2 outline-ink', match.inList && 'cursor-default opacity-55')}>
                                <input type="radio" name="match" className="size-4 accent-ink" disabled={match.inList} checked={picked === match.isin} onChange={() => setPicked(match.isin)} />
                                <span className="min-w-0">
                                    <span className="block font-medium">{match.name}</span>
                                    <span className="block text-[0.8125rem] text-ink-2">
                                        {[match.ticker, t(`instruments.form.kinds.${match.kind}`), match.isin, match.inList ? t('instruments.form.inList') : null].filter(Boolean).join(' · ')}
                                    </span>
                                </span>
                            </label>
                        ))}
                    </div>
                </fieldset>
            )}
            <TextField {...rate.field} />
            <SelectField
                label={t('instruments.form.taxTreatment')}
                hint={treatment ? t(`instruments.taxTreatmentHelp.${treatment}`) : t('instruments.form.taxTreatmentAuto')}
                value={treatment ?? AUTO}
                onChange={value => setTreatment(value === AUTO ? null : (value as TaxTreatment))}
                options={[{ value: AUTO, label: t('instruments.form.taxTreatmentPlaceholder') }, ...TAX_TREATMENTS.map(value => ({ value, label: t(`instruments.taxTreatments.${value}`) }))]}
            />
            {error && <Note kind="error">{error}</Note>}
            <Button type="submit" variant="solid" size="lg" busy={busy}>
                {t('instruments.form.add')}
            </Button>
        </form>
    );
}

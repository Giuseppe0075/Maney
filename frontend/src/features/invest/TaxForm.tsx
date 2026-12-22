import { useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { instrumentsApi } from '../../api/instruments';
import { useChanged } from '../../data/queries';
import { useFormError } from '../../data/useApiError';
import type { Instrument, TaxTreatment } from '../../types/investments';
import { TAX_TREATMENTS, taxRatePercent } from '../../utils/instruments';
import { Button } from '../../ui/Button';
import { SelectField, TextField } from '../../ui/Field';
import { Note } from '../../ui/States';
import { toast } from '../../ui/toast';
import { useTaxRate } from './useTaxRate';

/** The person's own tax settings for one instrument. */
export function TaxForm({ instrument, onDone }: { instrument: Instrument; onDone: () => void }) {
    const { t } = useTranslation();
    const changed = useChanged();
    const toFormError = useFormError();
    const rate = useTaxRate(taxRatePercent(instrument.taxRate));
    const [treatment, setTreatment] = useState<TaxTreatment>(instrument.taxTreatment);
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        const taxRate = rate.read();
        if (busy || taxRate == null) return;
        setError(null);
        setBusy(true);
        try {
            const saved = await instrumentsApi.updateSettings(instrument.id, { taxRate, taxTreatment: treatment });
            void changed();
            toast({ message: t('instruments.saved', { name: saved.name || saved.isin }) });
            onDone();
        } catch (err) {
            const result = toFormError(err);
            if (!result) return;
            const { taxRate: onRate, ...others } = result.fieldErrors;
            if (onRate) rate.setError(onRate);
            const rest = Object.values(others);
            if (rest.length > 0 || !onRate) setError([result.message, ...rest].join(' '));
        } finally {
            setBusy(false);
        }
    };
    return (
        <form onSubmit={submit} noValidate className="grid gap-5">
            <TextField {...rate.field} />
            <SelectField
                label={t('instruments.form.taxTreatment')}
                hint={t(`instruments.taxTreatmentHelp.${treatment}`)}
                value={treatment}
                onChange={value => setTreatment(value as TaxTreatment)}
                options={TAX_TREATMENTS.map(value => ({ value, label: t(`instruments.taxTreatments.${value}`) }))}
            />
            {error && <Note kind="error">{error}</Note>}
            <Button type="submit" variant="solid" size="lg" busy={busy}>
                {t('common.save')}
            </Button>
        </form>
    );
}

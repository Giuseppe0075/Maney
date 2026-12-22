import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { PERCENT_DECIMALS, useFormat } from '../../utils/format';
import { parseTaxRate } from '../../utils/instruments';

/** The tax rate as typed; `read()` gives the fraction to send, or null after showing why it can't be sent. */
export function useTaxRate(initialPercent: number) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [text, setText] = useState(() => fmt.toInput(initialPercent));
    const [error, setError] = useState<string>();
    const read = (): number | null => {
        const parsed = parseTaxRate(text, fmt.locale);
        if ('error' in parsed) {
            setError(parsed.error === 'tooManyDecimals' ? t('errors.tooManyDecimals', { count: PERCENT_DECIMALS }) : t('instruments.form.taxInvalid'));
            return null;
        }
        setError(undefined);
        return parsed.rate;
    };
    const field = {
        label: t('instruments.form.tax'),
        inputMode: 'decimal' as const,
        autoComplete: 'off',
        suffix: '%',
        value: text,
        error,
        onChange: (value: string) => {
            setText(value);
            setError(undefined);
        },
    };
    return { field, read, setError };
}

import { useId, type Ref } from 'react';
import { useFormat } from '../utils/format';
import { cx } from '../ui/cx';
import { amountPlaceholder } from './formTools';

interface Props {
    label: string;
    value: string;
    onChange: (value: string) => void;
    currency?: string;
    error?: string;
    hint?: string;
    autoFocus?: boolean;
    ref?: Ref<HTMLInputElement>;
}

/** The figure a form is about, typed as large as it is read elsewhere. */
export function AmountField({ label, value, onChange, currency = 'EUR', error, hint, autoFocus, ref }: Props) {
    const id = useId();
    const fmt = useFormat();
    return (
        <div>
            <label htmlFor={id} className="text-sm font-semibold">
                {label}
            </label>
            <div className={cx('flex items-baseline gap-3 border-b-2 pb-1 transition-colors focus-within:border-ink', error ? 'border-down' : 'border-line')}>
                <input
                    ref={ref}
                    id={id}
                    value={value}
                    onChange={event => onChange(event.currentTarget.value)}
                    placeholder={amountPlaceholder(fmt.locale)}
                    inputMode="decimal"
                    autoComplete="off"
                    enterKeyHint="done"
                    autoFocus={autoFocus}
                    aria-invalid={error ? true : undefined}
                    aria-describedby={error || hint ? `${id}-d` : undefined}
                    className="display num w-full min-w-0 bg-transparent text-5xl outline-none placeholder:text-ink-2/40"
                />
                <span className="text-lg font-semibold text-ink-2">{currency === 'EUR' ? '€' : currency}</span>
            </div>
            {(error || hint) && (
                <p id={`${id}-d`} className={cx('mt-1.5 text-sm', error ? 'font-medium text-down' : 'text-ink-2')}>
                    {error ?? hint}
                </p>
            )}
        </div>
    );
}

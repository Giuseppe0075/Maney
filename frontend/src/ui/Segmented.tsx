import { useId } from 'react';
import { motion } from 'motion/react';
import { cx } from './cx';

interface Props<T extends string> {
    label: string;
    value: T;
    options: readonly { value: T; label: string; title?: string }[];
    onChange: (value: T) => void;
    size?: 'sm' | 'md';
    /** On the coloured stage the track is a tint of the ink instead of a grey. */
    onStage?: boolean;
    full?: boolean;
    className?: string;
}

/** A few exclusive choices side by side; the pill slides to the chosen one. Arrow keys move, like any radio group. */
export function Segmented<T extends string>({ label, value, options, onChange, size = 'md', onStage, full, className }: Props<T>) {
    const id = useId();
    return (
        <div
            role="radiogroup"
            aria-label={label}
            className={cx('inline-flex max-w-full rounded-full p-1', onStage ? 'stage-fill' : 'bg-fill', full && 'w-full', className)}
        >
            {options.map((option, index) => {
                const active = option.value === value;
                return (
                    <button
                        key={option.value}
                        type="button"
                        role="radio"
                        aria-checked={active}
                        aria-label={option.title}
                        title={option.title}
                        tabIndex={active ? 0 : -1}
                        // Choosing what is already chosen changes nothing, as with any radio.
                        onClick={() => !active && onChange(option.value)}
                        onKeyDown={event => {
                            const step = event.key === 'ArrowRight' || event.key === 'ArrowDown' ? 1 : event.key === 'ArrowLeft' || event.key === 'ArrowUp' ? -1 : 0;
                            if (step === 0) return;
                            event.preventDefault();
                            const next = (index + step + options.length) % options.length;
                            onChange(options[next].value);
                            (event.currentTarget.parentElement?.children[next] as HTMLElement | undefined)?.focus();
                        }}
                        className={cx(
                            'relative rounded-full font-semibold whitespace-nowrap transition-colors',
                            size === 'sm' ? 'h-8 px-3 text-[0.8125rem]' : 'h-9 px-4 text-sm',
                            full && 'flex-1',
                            active ? (onStage ? 'text-stage' : 'text-ink') : 'text-ink/75 hover:text-ink',
                        )}
                    >
                        {active && (
                            <motion.span
                                layoutId={id}
                                transition={{ type: 'spring', stiffness: 520, damping: 40 }}
                                className={cx('absolute inset-0 rounded-full', onStage ? 'bg-ink' : 'bg-raised shadow-[0_1px_3px_rgb(0_0_0/0.16)] dark:bg-fill-2')}
                            />
                        )}
                        <span className="relative">{option.label}</span>
                    </button>
                );
            })}
        </div>
    );
}

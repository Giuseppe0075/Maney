import type { ComponentProps, ReactNode } from 'react';
import { Link, type LinkProps } from 'react-router-dom';
import { cx } from './cx';

export type ButtonVariant = 'solid' | 'soft' | 'stage' | 'ghost' | 'danger';

const VARIANTS: Record<ButtonVariant, string> = {
    solid: 'bg-ink text-bg hover:opacity-88',
    soft: 'bg-fill text-ink hover:bg-fill-2',
    stage: 'stage-fill text-ink hover:bg-ink/15',
    ghost: 'text-ink hover:bg-fill',
    danger: 'bg-down text-bg hover:opacity-88',
};

const SIZES = {
    sm: 'h-9 gap-1.5 rounded-full px-3.5 text-sm',
    md: 'h-11 gap-2 rounded-full px-5 text-[0.9375rem]',
    lg: 'h-13 gap-2 rounded-full px-6 text-base',
};

const BASE =
    'inline-flex shrink-0 select-none items-center justify-center whitespace-nowrap font-semibold transition-[background-color,opacity,scale] duration-150 active:scale-[0.97] disabled:opacity-45 disabled:active:scale-100';

interface Look {
    variant?: ButtonVariant;
    size?: keyof typeof SIZES;
}

export function Button({ variant = 'soft', size = 'md', busy, className, children, disabled, ...rest }: Look & { busy?: boolean } & ComponentProps<'button'>) {
    return (
        <button
            type="button"
            className={cx(BASE, VARIANTS[variant], SIZES[size], className)}
            disabled={disabled || busy}
            aria-busy={busy || undefined}
            {...rest}
        >
            {busy && <span aria-hidden className="size-4 animate-spin rounded-full border-2 border-current border-t-transparent" />}
            {children}
        </button>
    );
}

export function ButtonLink({ variant = 'soft', size = 'md', className, ...rest }: Look & LinkProps) {
    return <Link viewTransition className={cx(BASE, VARIANTS[variant], SIZES[size], className)} {...rest} />;
}

/** A round button with only an icon; `label` is its accessible name and tooltip. */
export function IconButton({
    label,
    variant = 'ghost',
    className,
    children,
    ...rest
}: { label: string; variant?: ButtonVariant; children: ReactNode } & ComponentProps<'button'>) {
    return (
        <button
            type="button"
            aria-label={label}
            title={label}
            className={cx(BASE, VARIANTS[variant], 'size-10 rounded-full', className)}
            {...rest}
        >
            {children}
        </button>
    );
}

/** A link inside text or at a section's end. */
export function TextLink({ className, ...rest }: LinkProps) {
    return (
        <Link
            viewTransition
            className={cx('font-semibold underline decoration-ink/25 decoration-2 underline-offset-4 transition-colors hover:decoration-ink', className)}
            {...rest}
        />
    );
}

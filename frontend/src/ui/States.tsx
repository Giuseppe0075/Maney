import type { ReactNode } from 'react';
import { IconAlertTriangle, IconInfoCircle } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { Button } from './Button';
import { cx } from './cx';

export function Skeleton({ className }: { className?: string }) {
    return <span aria-hidden className={cx('skeleton block', className)} />;
}

/** Placeholder rows while a list loads. */
export function LoadingRows({ rows = 4 }: { rows?: number }) {
    const { t } = useTranslation();
    return (
        <div role="status" className="grid gap-3">
            <span className="sr-only">{t('common.loading')}</span>
            {Array.from({ length: rows }, (_, i) => (
                <Skeleton key={i} className="h-12" />
            ))}
        </div>
    );
}

/** A message in the flow of the page: `warn` for something to look at, `error` for something that failed. */
export function Note({ kind = 'info', title, children, action, className }: { kind?: 'info' | 'warn' | 'error'; title?: string; children?: ReactNode; action?: ReactNode; className?: string }) {
    const Icon = kind === 'info' ? IconInfoCircle : IconAlertTriangle;
    return (
        <div role={kind === 'error' ? 'alert' : undefined} className={cx('flex items-start gap-3 rounded-2xl bg-fill px-4 py-3.5 text-sm [&_button.bg-fill]:bg-fill-2', className)}>
            <Icon size={19} className={cx('mt-px shrink-0', kind === 'error' && 'text-down', kind === 'warn' && 'text-warn')} />
            <div className="min-w-0 flex-1">
                {title && <p className="font-semibold">{title}</p>}
                {children && <div className="text-ink-2">{children}</div>}
            </div>
            {action}
        </div>
    );
}

export function LoadError({ message, onRetry }: { message: string; onRetry?: () => void }) {
    const { t } = useTranslation();
    return (
        <Note
            kind="error"
            title={t('errors.title')}
            action={
                onRetry && (
                    <Button size="sm" onClick={onRetry}>
                        {t('common.retry')}
                    </Button>
                )
            }
        >
            {message}
        </Note>
    );
}

export function Empty({ title, children, action }: { title: string; children?: ReactNode; action?: ReactNode }) {
    return (
        <div className="rounded-3xl bg-fill px-6 py-10 text-center">
            <p className="title text-lg">{title}</p>
            {children && <p className="mx-auto mt-1.5 max-w-md text-sm text-ink-2">{children}</p>}
            {action && <div className="mt-5">{action}</div>}
        </div>
    );
}

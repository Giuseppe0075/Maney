import { useRef, type ReactNode } from 'react';
import { Drawer } from '@base-ui/react/drawer';
import { IconX } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { cx } from './cx';
import { useIsPhone } from './media';

interface Props {
    open: boolean;
    onClose: () => void;
    title: string;
    description?: ReactNode;
    /** Hides the title visually when the content has its own opening. */
    quietTitle?: boolean;
    wide?: boolean;
    /** Opens with the focus on the panel itself: for contents with their own keys, where Enter must not press "close". */
    focusPanel?: boolean;
    children: ReactNode;
}

/** Where every form and detail opens: a panel at the side on a laptop, a sheet from the bottom on a phone (swipe to close). */
export function Sheet({ open, onClose, title, description, quietTitle, wide, focusPanel, children }: Props) {
    const { t } = useTranslation();
    const phone = useIsPhone();
    const panel = useRef<HTMLDivElement>(null);
    return (
        <Drawer.Root open={open} onOpenChange={next => !next && onClose()} swipeDirection={phone ? 'down' : 'right'}>
            <Drawer.Portal>
                <Drawer.Backdrop className="sheet-backdrop" />
                <Drawer.Viewport className={cx('fixed inset-0 z-70 flex', phone ? 'items-end' : 'justify-end')}>
                    <Drawer.Popup ref={panel} initialFocus={focusPanel ? panel : undefined} className={cx('sheet', phone ? 'sheet-bottom' : 'sheet-side')} data-wide={wide || undefined}>
                        {phone && <div aria-hidden className="mx-auto mt-2.5 h-1.5 w-11 rounded-full bg-fill-2" />}
                        <Drawer.Content className="px-5 pt-4 pb-6 md:px-7 md:pt-6">
                            <div className="mb-5 flex items-start justify-between gap-4">
                                <div className="min-w-0">
                                    <Drawer.Title className={quietTitle ? 'sr-only' : 'title text-2xl'}>{title}</Drawer.Title>
                                    {description && <Drawer.Description className="mt-1.5 text-sm text-ink-2">{description}</Drawer.Description>}
                                </div>
                                <Drawer.Close
                                    aria-label={t('common.close')}
                                    className="-mt-1 -mr-1 grid size-10 shrink-0 place-items-center rounded-full bg-fill transition-colors hover:bg-fill-2"
                                >
                                    <IconX size={18} />
                                </Drawer.Close>
                            </div>
                            {children}
                        </Drawer.Content>
                    </Drawer.Popup>
                </Drawer.Viewport>
            </Drawer.Portal>
        </Drawer.Root>
    );
}

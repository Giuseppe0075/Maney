import type { ReactNode } from 'react';
import { Menu as Base } from '@base-ui/react/menu';
import { IconDots } from '@tabler/icons-react';
import { cx } from './cx';

export interface MenuAction {
    label: string;
    icon?: ReactNode;
    onClick: () => void;
    danger?: boolean;
    hidden?: boolean;
}

/** The "…" of a row: everything that isn't its main action. */
export function Menu({ label, actions, trigger, className }: { label: string; actions: MenuAction[]; trigger?: ReactNode; className?: string }) {
    return (
        <Base.Root>
            <Base.Trigger
                aria-label={label}
                title={label}
                className={cx(
                    'inline-flex h-10 min-w-10 shrink-0 items-center justify-center rounded-full transition-colors hover:bg-fill data-popup-open:bg-fill',
                    className,
                )}
            >
                {trigger ?? <IconDots size={18} />}
            </Base.Trigger>
            <Base.Portal>
                <Base.Positioner sideOffset={6} align="end" className="z-75">
                    <Base.Popup className="pop min-w-48 p-1.5">
                        {actions
                            .filter(action => !action.hidden)
                            .map(action => (
                                <Base.Item
                                    key={action.label}
                                    onClick={action.onClick}
                                    className={cx(
                                        'flex min-h-10 cursor-pointer items-center gap-3 rounded-xl px-3 text-sm font-medium outline-none select-none data-highlighted:bg-fill',
                                        action.danger && 'text-down',
                                    )}
                                >
                                    {action.icon}
                                    {action.label}
                                </Base.Item>
                            ))}
                    </Base.Popup>
                </Base.Positioner>
            </Base.Portal>
        </Base.Root>
    );
}

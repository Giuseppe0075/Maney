import { Toast } from '@base-ui/react/toast';

export const toastManager = Toast.createToastManager();

interface Options {
    title?: string;
    message: string;
    /** `error` stays longer and is announced at once. */
    kind?: 'done' | 'error' | 'note';
    action?: { label: string; onClick: () => void };
    timeout?: number;
}

/** A short message at the bottom of the screen; `action` is usually "undo". */
export function toast({ title, message, kind = 'done', action, timeout }: Options): string {
    const id = toastManager.add({
        title,
        description: message,
        type: kind,
        priority: kind === 'error' ? 'high' : 'low',
        timeout: timeout ?? (kind === 'error' ? 9000 : action ? 7000 : 4000),
        actionProps: action && {
            children: action.label,
            onClick: () => {
                toastManager.close(id);
                action.onClick();
            },
        },
    });
    return id;
}

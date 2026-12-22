import { useEffect, useRef, useState } from 'react';
import { AlertDialog } from '@base-ui/react/alert-dialog';
import { useTranslation } from 'react-i18next';
import { Button } from './Button';
import { setConfirmHandler, type ConfirmRequest } from './confirm';

export function ConfirmHost() {
    const { t } = useTranslation();
    const [request, setRequest] = useState<ConfirmRequest | null>(null);
    const [open, setOpen] = useState(false);
    const answer = useRef<((value: boolean) => void) | null>(null);

    useEffect(() => {
        setConfirmHandler(next => {
            answer.current?.(false);
            setRequest(next);
            setOpen(true);
            return new Promise(resolve => {
                answer.current = resolve;
            });
        });
    }, []);

    const settle = (value: boolean) => {
        setOpen(false);
        answer.current?.(value);
        answer.current = null;
    };

    return (
        <AlertDialog.Root open={open} onOpenChange={next => !next && settle(false)}>
            <AlertDialog.Portal>
                <AlertDialog.Backdrop className="sheet-backdrop z-80" />
                <AlertDialog.Popup className="pop fixed top-1/2 left-1/2 z-85 w-[min(26rem,calc(100vw-2rem))] -translate-x-1/2 -translate-y-1/2 rounded-3xl p-6">
                    <AlertDialog.Title className="title text-xl">{request?.title}</AlertDialog.Title>
                    <AlertDialog.Description className="mt-2 text-[0.9375rem] text-ink-2">{request?.message}</AlertDialog.Description>
                    <div className="mt-6 flex justify-end gap-2">
                        <Button onClick={() => settle(false)}>{t('common.cancel')}</Button>
                        <Button variant={request?.danger ? 'danger' : 'solid'} onClick={() => settle(true)}>
                            {request?.action}
                        </Button>
                    </div>
                </AlertDialog.Popup>
            </AlertDialog.Portal>
        </AlertDialog.Root>
    );
}

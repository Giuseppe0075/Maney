import { Toast } from '@base-ui/react/toast';
import { IconAlertTriangle, IconCheck, IconX } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { toastManager } from './toast';

function List() {
    const { t } = useTranslation();
    const { toasts } = Toast.useToastManager();
    return toasts.map(item => (
        <Toast.Root key={item.id} toast={item} swipeDirection={['down', 'right']} className="toast">
            <Toast.Content className="flex items-center gap-3 py-3 pr-2.5 pl-4 transition-opacity data-behind:opacity-0 data-expanded:opacity-100">
                {item.type === 'error' ? <IconAlertTriangle size={19} className="shrink-0" /> : item.type === 'done' ? <IconCheck size={19} className="shrink-0" /> : null}
                <div className="min-w-0 flex-1 text-sm">
                    <Toast.Title className="font-semibold empty:hidden" />
                    <Toast.Description className="opacity-85" />
                </div>
                {item.actionProps && <Toast.Action className="h-9 shrink-0 rounded-full bg-bg/18 px-3.5 text-sm font-semibold hover:bg-bg/28" />}
                <Toast.Close aria-label={t('common.close')} className="grid size-9 shrink-0 place-items-center rounded-full opacity-70 hover:opacity-100">
                    <IconX size={16} />
                </Toast.Close>
            </Toast.Content>
        </Toast.Root>
    ));
}

export function Toaster() {
    return (
        <Toast.Provider toastManager={toastManager} limit={3}>
            <Toast.Portal>
                <Toast.Viewport className="fixed right-4 bottom-[calc(6.5rem+env(safe-area-inset-bottom))] left-4 z-90 mx-auto max-w-[25rem] md:right-6 md:bottom-6 md:left-auto md:mx-0 md:w-[25rem]">
                    <List />
                </Toast.Viewport>
            </Toast.Portal>
        </Toast.Provider>
    );
}

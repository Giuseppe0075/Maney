import { useState } from 'react';
import { toast } from '../ui/toast';
import { useChanged } from './queries';
import { useApiError } from './useApiError';

/** One-click writes (archive, delete, skip...): runs one at a time, then refreshes everything and says how it went. */
export function useAction() {
    const changed = useChanged();
    const showError = useApiError();
    const [busy, setBusy] = useState(false);
    const run = async (work: () => Promise<unknown>, done?: string): Promise<boolean> => {
        setBusy(true);
        try {
            await work();
            await changed();
            if (done) toast({ message: done });
            return true;
        } catch (err) {
            const message = showError(err);
            if (message) toast({ message, kind: 'error' });
            return false;
        } finally {
            setBusy(false);
        }
    };
    return { busy, run };
}

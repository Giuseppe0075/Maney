import { useState } from 'react';
import { useChanged } from './queries';
import { useFormError } from './useApiError';

type Errors = Partial<Record<string, string>>;

/** What every plain form needs: its fields' errors, the general one, and a send that fills them from the answer. */
export function useSubmit() {
    const changed = useChanged();
    const toFormError = useFormError();
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState<string | null>(null);
    const [fields, setFields] = useState<Errors>({});

    /**
     * Nothing is sent while `found` has errors. `known` are the fields that show their own message; the messages of the
     * others go in the general one. `explain` may turn a failure into fields' errors first.
     */
    const submit = async (found: Errors, known: readonly string[], work: () => Promise<unknown>, explain?: (err: unknown) => Errors | null): Promise<boolean> => {
        const problems = Object.fromEntries(Object.entries(found).filter(([, message]) => message));
        setFields(problems);
        setError(null);
        if (busy || Object.keys(problems).length > 0) return false;
        setBusy(true);
        try {
            await work();
            void changed();
            return true;
        } catch (err) {
            const explained = explain?.(err);
            if (explained) {
                setFields(explained);
                return false;
            }
            const result = toFormError(err);
            if (!result) return false;
            const placed = Object.entries(result.fieldErrors).filter(([name]) => known.includes(name));
            const loose = Object.entries(result.fieldErrors).filter(([name]) => !known.includes(name));
            setFields(Object.fromEntries(placed));
            if (loose.length > 0 || placed.length === 0) setError([result.message, ...loose.map(([, message]) => message)].join(' '));
            return false;
        } finally {
            setBusy(false);
        }
    };
    /** Clears a field's error as soon as it changes. */
    const clear = (name: string) => setFields(previous => (previous[name] ? { ...previous, [name]: undefined } : previous));
    return { busy, error, fields, submit, clear };
}

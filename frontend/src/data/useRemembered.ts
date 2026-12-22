import { useCallback, useState } from 'react';
import { readStorage, writeStorage } from '../utils/storage';

/** A choice of view (one of `options`) that this browser remembers. */
export function useRemembered<T extends string>(key: string, options: readonly T[], initial: T): [T, (value: T) => void] {
    const [value, setValue] = useState<T>(() => options.find(option => option === readStorage(key)) ?? initial);
    const change = useCallback(
        (next: T) => {
            setValue(next);
            writeStorage(key, next);
        },
        [key],
    );
    return [value, change];
}

/** What this browser remembers. Private windows and full disks may refuse: then nothing is remembered. */
export function readStorage(key: string): string | null {
    try {
        return localStorage.getItem(key);
    } catch {
        return null;
    }
}

/** Null forgets it. */
export function writeStorage(key: string, value: string | null) {
    try {
        if (value === null) localStorage.removeItem(key);
        else localStorage.setItem(key, value);
    } catch {
        // Not remembered: nothing depends on it.
    }
}

import { useSyncExternalStore } from 'react';

/** Light or dark: the saved choice, or the system's (public/color-scheme.js applies the same before React starts). */
export type SchemeChoice = 'auto' | 'light' | 'dark';

const KEY = 'maney.color-scheme';
const system = window.matchMedia('(prefers-color-scheme: dark)');
const listeners = new Set<() => void>();

function read(): SchemeChoice {
    try {
        const saved = localStorage.getItem(KEY);
        return saved === 'light' || saved === 'dark' ? saved : 'auto';
    } catch {
        return 'auto';
    }
}

let choice = read();
const resolved = (): 'light' | 'dark' => (choice === 'auto' ? (system.matches ? 'dark' : 'light') : choice);

function apply() {
    document.documentElement.dataset.scheme = resolved();
    listeners.forEach(listener => listener());
}

system.addEventListener('change', apply);

export function setScheme(next: SchemeChoice) {
    choice = next;
    try {
        if (next === 'auto') localStorage.removeItem(KEY);
        else localStorage.setItem(KEY, next);
    } catch {
        // Private mode: the choice lasts for this visit only.
    }
    apply();
}

const subscribe = (listener: () => void) => {
    listeners.add(listener);
    return () => listeners.delete(listener);
};

export const useSchemeChoice = () => useSyncExternalStore(subscribe, () => choice);
export const useScheme = () => useSyncExternalStore(subscribe, resolved);

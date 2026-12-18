import { useSyncExternalStore } from 'react';

// Hides every amount of money on screen, to show the app to someone without showing them how much the user has.
// Kept on this device only, so a reload or a closed tab doesn't reveal the figures in the middle of a demo.
const KEY = 'maney.hide-amounts';
const listeners = new Set<() => void>();

function read(): boolean {
    try {
        return localStorage.getItem(KEY) === '1';
    } catch {
        return false;
    }
}

let hidden = read();

export const amountsHidden = () => hidden;

export function setAmountsHidden(value: boolean): void {
    hidden = value;
    try {
        if (value) localStorage.setItem(KEY, '1');
        else localStorage.removeItem(KEY);
    } catch {
        // Private mode without storage: the switch still works until the page reloads.
    }
    listeners.forEach(listener => listener());
}

const subscribe = (listener: () => void) => {
    listeners.add(listener);
    return () => listeners.delete(listener);
};

export const useAmountsHidden = () => useSyncExternalStore(subscribe, amountsHidden);

import { useLayoutEffect } from 'react';
import type { Room } from './paths';
import { useScheme } from './scheme';

/** The stage colours of styles.css as hex, for the browser's own bar (it can't read a CSS variable). */
const BAR: Record<Room, { light: string; dark: string }> = {
    worth: { light: '#cddffe', dark: '#1a284e' },
    flows: { light: '#fbe7ab', dark: '#2f2519' },
    invest: { light: '#bcefcf', dark: '#122f20' },
    settings: { light: '#e8e6ec', dark: '#242227' },
};

/** Paints the app in the room's colours. */
export function useRoom(room: Room) {
    const scheme = useScheme();
    useLayoutEffect(() => {
        document.documentElement.dataset.room = room;
        document.querySelector('meta[name="theme-color"]')?.setAttribute('content', BAR[room][scheme]);
    }, [room, scheme]);
}

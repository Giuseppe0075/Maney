import { createTheme, localStorageColorSchemeManager } from '@mantine/core';

/** Also the PWA manifest's theme_color (vite.config.ts) and the icons' background (scripts/generate-icons.mjs). */
export const THEME_COLOR = '#0ca678';

export const theme = createTheme({
    primaryColor: 'teal',
    primaryShade: { light: 7, dark: 6 },
    defaultRadius: 'md',
    cursorType: 'pointer',
    respectReducedMotion: true,
    focusRing: 'auto',
});

/** Light/dark choice; "auto" (the default) follows the system. */
export const colorSchemeManager = localStorageColorSchemeManager({ key: 'maney.color-scheme' });

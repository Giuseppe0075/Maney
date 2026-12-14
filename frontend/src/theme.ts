import { createTheme, localStorageColorSchemeManager, type CSSVariablesResolver } from '@mantine/core';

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

/**
 * Chart series colours, one CSS variable per categorical slot, with their own steps for the dark scheme (checked with
 * the dataviz validator: lightness band, chroma, colour-blind separation of neighbours; dark steps against Mantine's
 * dark card surface). Slots are assigned in this fixed order and follow the entity, never its rank. Four light steps sit
 * under 3:1 on white, so every chart has a table or labels next to it with the same numbers.
 */
const VIZ_LIGHT = ['#257de0', '#f47230', '#00b894', '#f2a600', '#ee7fac', '#008a17', '#6a4ce2'];
const VIZ_DARK = ['#338ced', '#e76624', '#00a888', '#d28e05', '#e24d8b', '#0aac23', '#9887ef'];

const vizVariables = (colors: string[]) =>
    Object.fromEntries(colors.map((color, index) => [`--maney-viz-${index + 1}`, color]));

export const cssVariablesResolver: CSSVariablesResolver = () => ({
    variables: {},
    // --maney-card-bg: a Card's background (Mantine has no variable for it), for sticky table cells inside cards.
    // --maney-slice-*: the neutral parts of a breakdown (small slices, "Altro", "Non classificato"), fading in that order.
    light: {
        ...vizVariables(VIZ_LIGHT),
        '--maney-card-bg': 'var(--mantine-color-white)',
        '--maney-slice-small': 'var(--mantine-color-gray-6)',
        '--maney-slice-other': 'var(--mantine-color-gray-5)',
        '--maney-slice-unclassified': 'var(--mantine-color-gray-3)',
    },
    dark: {
        ...vizVariables(VIZ_DARK),
        '--maney-card-bg': 'var(--mantine-color-dark-6)',
        '--maney-slice-small': 'var(--mantine-color-dark-1)',
        '--maney-slice-other': 'var(--mantine-color-dark-2)',
        '--maney-slice-unclassified': 'var(--mantine-color-dark-3)',
    },
});

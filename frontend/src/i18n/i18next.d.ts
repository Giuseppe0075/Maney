import 'i18next';
import type it from './it.json';

// Typed keys: t('...') only accepts keys that exist in the Italian locale file.
declare module 'i18next' {
    interface CustomTypeOptions {
        defaultNS: 'translation';
        resources: { translation: typeof it };
        returnNull: false;
    }
}

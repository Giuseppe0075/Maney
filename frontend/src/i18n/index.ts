import i18n from 'i18next';
import { initReactI18next } from 'react-i18next';
import it from './it.json';
import en from './en.json';

export type Language = 'it' | 'en';

export const LANGUAGES: readonly Language[] = ['it', 'en'];

const STORAGE_KEY = 'maney.language';

/** English must have every Italian key (Italian is the reference and the default). */
const english: typeof it = en;

function savedLanguage(): Language {
    try {
        const saved = localStorage.getItem(STORAGE_KEY);
        return saved === 'en' ? 'en' : 'it';
    } catch {
        return 'it';
    }
}

function applyToDocument(language: string) {
    document.documentElement.lang = language;
}

const initial = savedLanguage();

void i18n.use(initReactI18next).init({
    resources: { it: { translation: it }, en: { translation: english } },
    lng: initial,
    fallbackLng: 'it',
    supportedLngs: LANGUAGES,
    interpolation: { escapeValue: false }, // React escapes already
    returnNull: false,
});
applyToDocument(initial);

i18n.on('languageChanged', language => {
    applyToDocument(language);
    try {
        localStorage.setItem(STORAGE_KEY, language);
    } catch {
        // Private mode: the choice lasts for this visit only.
    }
});

export const currentLanguage = (): Language => (i18n.resolvedLanguage === 'en' ? 'en' : 'it');

export default i18n;

import { BUILT_IN_FORMATS, type UploadPreset } from '../types/bankImport';

/**
 * The upload page's format select: its values are strings, `preset:<PRESET>` for a built-in format, `mapping:<id>` for a
 * saved mapping, `new` for a mapping not saved yet.
 */
export type FormatChoice =
    | { kind: 'preset'; preset: UploadPreset }
    | { kind: 'mapping'; mappingId: number }
    | { kind: 'new' };

export const NEW_MAPPING = 'new';

export const presetValue = (preset: UploadPreset) => `preset:${preset}`;
export const mappingValue = (id: number) => `mapping:${id}`;

/** The choice a select value stands for, or null for a value this page never offers. */
export function parseFormatValue(value: string): FormatChoice | null {
    if (value === NEW_MAPPING) return { kind: 'new' };
    if (value.startsWith('preset:')) {
        const preset = BUILT_IN_FORMATS.find(p => `preset:${p}` === value);
        return preset ? { kind: 'preset', preset } : null;
    }
    const id = /^mapping:(\d+)$/.exec(value);
    return id ? { kind: 'mapping', mappingId: Number(id[1]) } : null;
}

/** The account's own saved mapping when it has one (it is never recognised by itself), else Automatic. */
export function defaultFormatValue(accountMappingId: number | null | undefined): string {
    return accountMappingId != null ? mappingValue(accountMappingId) : presetValue('AUTO');
}

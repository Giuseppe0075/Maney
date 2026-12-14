import { api } from './client';
import type { BankMapping, BankMappingRequest, PresetInfo } from '../types/bankImport';

export const bankMappingsApi = {
    /** The built-in presets with their settings (null for the ones not read through a column mapping). */
    presets: () => api.get<PresetInfo[]>('/bank-mappings/presets'),
    list: () => api.get<BankMapping[]>('/bank-mappings'),
    /** 400 when the settings cannot read a file (e.g. a date format without day, month and year); 409 on a taken name. */
    create: (body: BankMappingRequest) => api.post<BankMapping>('/bank-mappings', body),
    update: (id: number, body: BankMappingRequest) => api.put<BankMapping>(`/bank-mappings/${id}`, body),
    /** Imports keep their own copy of the mapping, so deleting one changes none of them. */
    delete: (id: number) => api.delete(`/bank-mappings/${id}`),
};

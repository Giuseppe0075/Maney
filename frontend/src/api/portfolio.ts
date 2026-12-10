import { api } from './client';
import type { IlliquidAsset, IlliquidAssetInput, Portfolio } from '../types/portfolio';

export const portfolioApi = {
    get: () => api.get<Portfolio>('/user/portfolio'),
};

export const illiquidAssetApi = {
    get: (id: number | string) => api.get<IlliquidAsset>(`/user/portfolio/illiquid-assets/${id}`),
    create: (asset: IlliquidAssetInput) => api.post<IlliquidAsset>('/user/portfolio/illiquid-assets', asset),
    update: (id: number | string, asset: IlliquidAssetInput) =>
        api.put<IlliquidAsset>(`/user/portfolio/illiquid-assets/${id}`, asset),
    remove: (id: number | string) => api.delete(`/user/portfolio/illiquid-assets/${id}`),
};

export interface IlliquidAsset {
    id: number;
    name: string;
    description: string | null;
    estimatedValue: number;
    currency: string;
}

/** Body of create/update requests. */
export interface IlliquidAssetInput {
    name: string;
    description: string;
    estimatedValue: number;
}

export interface Portfolio {
    id: number;
    illiquidAssets: IlliquidAsset[];
}

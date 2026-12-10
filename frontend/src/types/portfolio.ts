export interface IlliquidAsset {
    id: number;
    name: string;
    description: string | null;
    estimatedValue: number;
}

/** Body of create/update requests. */
export interface IlliquidAssetInput {
    name: string;
    description: string;
    estimatedValue: number;
}

export interface LiquidityAccount {
    name: string;
    institution: string;
    currency: string;
    balance: number;
}

export interface Portfolio {
    id: number;
    illiquidAssets: IlliquidAsset[];
    liquidityAccounts: LiquidityAccount[];
}

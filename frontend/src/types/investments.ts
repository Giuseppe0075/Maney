import type { RowIssue } from './ledger';

export type AssetClass = 'EQUITY' | 'BOND' | 'COMMODITY' | 'MONEY_MARKET' | 'OTHER';
export type TradeSide = 'BUY' | 'SELL';
/**
 * How Italian tax treats the instrument's gains. FUND (funds, ETFs): each gain is taxed on its own and no loss offsets it.
 * OTHER (ETCs, shares): gains are "redditi diversi", which losses offset.
 */
export type TaxTreatment = 'FUND' | 'OTHER';

/** Latest quote of an instrument, in the currency the instrument is quoted in. */
export interface Quote {
    price: number;
    currency: string;
    previousClose: number | null;
    /** Market time of the quote. */
    quotedAt: string;
    fetchedAt: string;
    /** Where the quote comes from, e.g. the venue XETR, XFRA or XGAT. */
    source?: string;
}

/** The issuers whose product pages Maney reads country and sector weights from (docs/exposure-sources.md). */
export type ExposureIssuer = 'ISHARES' | 'VANGUARD' | 'INVESCO' | 'JUSTETF';

/** An instrument's link to its fund page, as the instrument list shows it. */
export interface InstrumentExposureSource {
    issuer: ExposureIssuer;
    /** Why the last fetch failed; null when it worked. */
    error: string | null;
}

/** What kind of product the server found the instrument to be; it picks the default tax treatment from it. */
export type ProductType = 'ETF' | 'ETC' | 'ETN' | 'STOCK' | 'OTHER';

/**
 * One of the user's instruments. Instruments are shared and server-managed: name, listing (exchange, currency, symbol),
 * asset class, product type, prices, history and breakdowns are found by ISIN and are the same for every user. Only the
 * tax rate and tax treatment are the user's own settings for their link to the instrument.
 */
export interface Instrument {
    id: number;
    isin: string;
    name: string;
    /** The listing's symbol, when the server has one. */
    symbol?: string | null;
    /** The venue the server prices the instrument from, e.g. XETR. */
    exchange?: string | null;
    currency: string;
    assetClass: AssetClass;
    /** Null while the server doesn't know it yet. */
    productType: ProductType | null;
    /** True while the server is still resolving the listing or loading the price history. */
    pending: boolean;
    /** The user's own rate, as a fraction: 0.26 means 26%. */
    taxRate: number;
    /** The user's own treatment. */
    taxTreatment: TaxTreatment;
    quote: Quote | null;
    /** The fund page the breakdowns are read from; null or absent when there is none. Display only. */
    exposureSource?: InstrumentExposureSource | null;
}

/**
 * Body of `POST /instruments`: adds a shared instrument to the user's list by ISIN. Without a tax treatment the server
 * picks it from the product type; without a rate it uses its default.
 */
export interface InstrumentAddRequest {
    isin: string;
    taxRate?: number | null;
    taxTreatment?: TaxTreatment | null;
}

/** `GET /instruments/search?ticker=`: a share or fund with that ticker, to add by its ISIN. */
export interface TickerMatch {
    isin: string;
    name: string;
    kind: 'STOCK' | 'FUND';
    /** The ticker that matched: the home market's (AAPL) or the German one (APC). */
    ticker: string;
    /** Already in the user's instruments. */
    inList: boolean;
}

/** Body of `PUT /instruments/{id}`: the user's own tax settings for the instrument, both required. */
export interface InstrumentSettingsRequest {
    taxRate: number;
    taxTreatment: TaxTreatment;
}

export interface TradeRequest {
    /** ISO date (yyyy-mm-dd). */
    date: string;
    side: TradeSide;
    instrumentId: number;
    /** Null: the trade moves no money (the purchase is already booked as an expense). */
    accountId: number | null;
    quantity: number;
    /** Gross amount, without fees and taxes. */
    amount: number;
    fees?: number | null;
    /** Only for SELL: capital-gains tax withheld by the broker. */
    taxes?: number | null;
    note?: string | null;
}

export interface Trade {
    id: number;
    transactionId: number;
    date: string;
    side: TradeSide;
    instrumentId: number;
    /** Null when the trade moves no money. */
    accountId: number | null;
    quantity: number;
    amount: number;
    fees: number;
    taxes: number;
    /** amount / quantity. */
    unitPrice: number;
    /** What the buy cost or the sell yielded, net of fees and taxes (whether or not an account moved). */
    cashAmount: number;
    note: string | null;
}

export interface TradeFilter {
    instrumentId?: number;
    accountId?: number;
    from?: string;
    to?: string;
    page?: number;
    size?: number;
}

/** Holdings totals in EUR. Values derived from market prices are null when no position has a price. */
export interface HoldingsTotals {
    /** Only the positions with a price, so marketValue − costBasis is the unrealised gain. */
    costBasis: number;
    marketValue: number | null;
    unrealizedGain: number | null;
    /** Percent value: 14.7 means 14.7%. */
    unrealizedGainPct: number | null;
    estimatedTax: number | null;
    netGain: number | null;
    dayChange: number | null;
    realizedGain: number;
    /** Losses that no gain absorbs today; they can offset future gains of ETCs and shares (≥ 0). */
    offsettableLosses: number;
    /** The tax those losses could save at most (≥ 0). */
    lossTaxCredit: number;
    /** Cost basis of the positions without a price, left out of costBasis (≥ 0). */
    unvaluedCostBasis: number;
    /** Open positions without a price. */
    missingPrices: number;
}

export interface Position {
    instrumentId: number;
    name: string;
    isin: string;
    symbol: string | null;
    assetClass: AssetClass;
    quantity: number;
    averageCost: number | null;
    costBasis: number;
    /** Quote in the instrument's currency. */
    quotePrice: number | null;
    quoteCurrency: string | null;
    quotedAt: string | null;
    /** Quote converted to EUR. */
    price: number | null;
    marketValue: number | null;
    unrealizedGain: number | null;
    unrealizedGainPct: number | null;
    estimatedTax: number | null;
    netGain: number | null;
    dayChange: number | null;
    dayChangePct: number | null;
    realizedGain: number;
    realizedTaxes: number;
    weightPct: number | null;
}

export interface Holdings {
    currency: 'EUR';
    lastQuoteAt: string | null;
    /** True while a background price refresh runs. */
    refreshing: boolean;
    totals: HoldingsTotals;
    positions: Position[];
}

/** Report of the "Log Transazioni" import. */
export interface TradeImportReport {
    dryRun: boolean;
    rowsRead: number;
    trades: number;
    duplicates: number;
    firstDate: string | null;
    lastDate: string | null;
    newInstruments: string[];
    positions: { instrument: string; quantity: number; invested: number }[];
    errors: RowIssue[];
    warnings: RowIssue[];
}

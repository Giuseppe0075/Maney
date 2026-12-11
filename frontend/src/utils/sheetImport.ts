/**
 * Categories of the "Log Entrate/Uscite" tab left out by default: the PAC purchases, which "Log Transazioni" books
 * again as trades (importing both would take the money out twice).
 */
export function defaultSkippedCategories(labels: string[]): string[] {
    return labels.filter(label => /(^|[^\p{L}\p{N}])pac($|[^\p{L}\p{N}])/iu.test(label));
}

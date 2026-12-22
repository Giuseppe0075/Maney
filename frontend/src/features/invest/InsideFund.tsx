import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { IconExternalLink } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { instrumentsApi } from '../../api/instruments';
import { useApiError } from '../../data/useApiError';
import type { ExposureWeight, InstrumentExposure } from '../../types/analysis';
import type { AssetClass } from '../../types/investments';
import { automaticPending, exposureListState, exposureMode, exposureRead, type ExposureList, type ExposureListState } from '../../utils/exposureSource';
import { useFormat } from '../../utils/format';
import { LoadError, LoadingRows, Note } from '../../ui/States';
import { useSliceName } from './sliceName';

const SHOWN = 8;

const ORIGIN: Partial<Record<ExposureListState, 'JUSTETF' | 'TYPED' | 'pending' | 'none'>> = { justEtf: 'JUSTETF', typed: 'TYPED', pending: 'pending', missing: 'none' };

/** Countries and sectors of one instrument, with where they were read and how old they are. */
export function InsideFund({ id, assetClass }: { id: number; assetClass: AssetClass }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const showError = useApiError();
    const [now] = useState(() => Date.now());
    const { data: exposure, error, refetch } = useQuery({ queryKey: ['instrumentExposure', id], queryFn: () => instrumentsApi.exposure(id) });
    if (error && !exposure) return <LoadError message={showError(error) ?? ''} onRetry={() => void refetch()} />;
    if (!exposure) return <LoadingRows />;

    const mode = exposureMode(exposure);
    const read = exposureRead(exposure);
    const issuer = t(`exposure.source.issuers.${exposure.source?.issuer ?? 'JUSTETF'}`);
    const url = exposure.source?.url ?? exposure.justEtfUrl;
    return (
        <>
            <div className="grid gap-10 md:grid-cols-2">
                <List exposure={exposure} list="countries" used />
                <List exposure={exposure} list="sectors" used={assetClass === 'EQUITY'} instead={assetClass === 'EQUITY' ? undefined : t('exposure.nonEquitySectors', { name: t(`assetClasses.${assetClass}`) })} />
            </div>
            {read?.error && (
                <Note kind="warn" className="mt-6">
                    <span className="wrap-anywhere">{t('exposure.source.lastError', { error: read.error })}</span>
                </Note>
            )}
            <p className="mt-6 text-sm text-ink-2">
                {mode === 'manual'
                    ? exposure.updatedAt
                        ? t('exposure.updated', { date: fmt.dateTime(exposure.updatedAt) })
                        : t('exposure.noSource')
                    : automaticPending(exposure)
                      ? t('exposure.automatic.pending')
                      : [
                            read?.asOf ? t('exposure.source.line', { issuer, date: fmt.date(read.asOf) }) : t('exposure.source.lineNoDate', { issuer }),
                            read?.fetchedAt ? t(read.error ? 'exposure.source.attempted' : 'exposure.source.fetched', { age: fmt.age(read.fetchedAt, now) }) : null,
                        ]
                            .filter(Boolean)
                            .join(' · ')}{' '}
                {url && (
                    <a href={url} target="_blank" rel="noopener noreferrer" className="inline-flex items-center gap-1 font-semibold text-ink underline underline-offset-4">
                        {exposure.source ? t('exposure.source.open', { issuer }) : t('exposure.source.openJustEtf')}
                        <IconExternalLink size={14} aria-hidden />
                        <span className="sr-only">({t('exposure.source.newTab')})</span>
                    </a>
                )}
            </p>
        </>
    );
}

function List({ exposure, list, used, instead }: { exposure: InstrumentExposure; list: ExposureList; used: boolean; instead?: string }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [all, setAll] = useState(false);
    const nameOf = useSliceName(list === 'countries' ? 'COUNTRY' : 'SECTOR');
    const weights: ExposureWeight[] = [...exposure[list]].sort((a, b) => b.weight - a.weight);
    // In hundredths, so that the sum of weights with two decimals is exact.
    const other = (10000 - weights.reduce((sum, w) => sum + Math.round(w.weight * 100), 0)) / 100;
    const top = weights[0]?.weight ?? 1;
    const mode = exposureMode(exposure);
    const origin = mode === 'manual' ? undefined : ORIGIN[exposureListState(exposure, list, used)];
    const from = list === 'sectors' && weights.length > 0 ? (exposure.sectorsOrigin === 'JUSTETF' ? 'justEtf' : exposure.sectorsOrigin === 'PAGE' && exposure.source?.issuer === 'VANGUARD' ? 'icb' : null) : null;
    return (
        <div>
            <h3 className="mb-3 font-semibold">{t(`exposure.${list}`)}</h3>
            {weights.length === 0 ? (
                <p className="text-sm text-ink-2">{instead ?? t('exposure.automatic.noWeights')}</p>
            ) : (
                <ul className="grid gap-2.5">
                    {(all ? weights : weights.slice(0, SHOWN)).map(weight => (
                        <li key={weight.key}>
                            <span className="flex justify-between gap-4 text-[0.9375rem]">
                                <span className="truncate">{nameOf({ key: weight.key, kind: 'slice' })}</span>
                                <span className="num font-semibold">{fmt.pct(weight.weight)}</span>
                            </span>
                            <span aria-hidden className="mt-1 block h-1.5 rounded-full bg-fill-2">
                                <span className="block h-full rounded-full bg-mark" style={{ width: `${(weight.weight / top) * 100}%` }} />
                            </span>
                        </li>
                    ))}
                </ul>
            )}
            {weights.length > SHOWN && (
                <button type="button" aria-expanded={all} onClick={() => setAll(!all)} className="mt-2 h-10 text-sm font-semibold underline underline-offset-4">
                    {all ? t('flows.fewer') : t('instrument.allWeights', { count: weights.length })}
                </button>
            )}
            {weights.length > 0 && other > 0 && <p className="num mt-2 text-sm text-ink-2">{t('exposure.other', { other: fmt.pct(other) })}</p>}
            {from && <p className="mt-2 text-[0.8125rem] text-ink-2">{t(`exposure.source.${from}`)}</p>}
            {origin && <p className="mt-2 text-[0.8125rem] text-ink-2">{t(`exposure.${mode === 'linked' ? 'source' : 'automatic'}.origin.${origin}`)}</p>}
        </div>
    );
}

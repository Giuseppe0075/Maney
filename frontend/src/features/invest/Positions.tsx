import { Link } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { PATHS } from '../../app/paths';
import { Spark } from '../../charts/Spark';
import type { Position } from '../../types/investments';
import type { NetWorthMonth } from '../../types/reports';
import { tone, useFormat } from '../../utils/format';
import { monthEndPrices } from '../../utils/returns';
import { cx } from '../../ui/cx';

const TREND_MONTHS = 12;

/** What is held, largest first: worth, share, price over the last year and gain. Each opens its own page. */
export function Positions({ positions, months }: { positions: Position[]; months: NetWorthMonth[] }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    return (
        <ul className="grid gap-1">
            {positions.map(p => {
                const prices = monthEndPrices(months, p.instrumentId).slice(-TREND_MONTHS).map(point => point.price);
                return (
                    <li key={p.instrumentId}>
                        <Link
                            to={`${PATHS.invest}/${p.instrumentId}`}
                            viewTransition
                            className="group relative grid grid-cols-[1fr_auto] items-center gap-x-6 gap-y-1 overflow-hidden rounded-[1.125rem] px-4 py-3.5 transition-colors hover:bg-fill md:grid-cols-[minmax(0,1fr)_7rem_9rem_9rem]"
                        >
                            {/* Its share of the total, as light behind the row. */}
                            <span aria-hidden className="absolute inset-y-0 left-0 rounded-[1.125rem] bg-sun-wash transition-[width] duration-700" style={{ width: `${Math.min(100, p.weightPct ?? 0)}%` }} />
                            <span className="relative min-w-0">
                                <span className="line-clamp-2 text-[1.0625rem] font-semibold md:line-clamp-1">{p.name}</span>
                                <span className="num block text-sm text-ink-2">
                                    {[t(`assetClasses.${p.assetClass}`), p.weightPct == null ? null : t('invest.weight', { pct: fmt.pct(p.weightPct) })].filter(Boolean).join(' · ')}
                                </span>
                            </span>
                            <span className="relative max-md:hidden">
                                <Spark values={prices} color="var(--ink)" width={110} height={34} zero={false} />
                            </span>
                            <span className="num relative text-right font-semibold max-md:col-start-2 max-md:row-start-1">{p.marketValue == null ? t('invest.noPrice') : fmt.money(p.marketValue)}</span>
                            <span className={cx('num relative text-right text-sm font-medium max-md:col-start-2', tone(p.unrealizedGain))}>
                                {fmt.signedMoney(p.unrealizedGain)}
                                <span className="block">{fmt.signedPct(p.unrealizedGainPct)}</span>
                            </span>
                        </Link>
                    </li>
                );
            })}
        </ul>
    );
}

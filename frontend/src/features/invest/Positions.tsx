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

/** What is held, largest first: worth, share, price over the last year (red when the position is at a loss) and gain. Each opens its own page. */
export function Positions({ positions, months }: { positions: Position[]; months: NetWorthMonth[] }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    return (
        <ul className="grid">
            {positions.map(p => {
                const prices = monthEndPrices(months, p.instrumentId).slice(-TREND_MONTHS).map(point => point.price);
                return (
                    <li key={p.instrumentId} className="border-b border-line last:border-0">
                        <Link
                            to={`${PATHS.invest}/${p.instrumentId}`}
                            viewTransition
                            className="-mx-4 grid grid-cols-[1fr_auto] items-center gap-x-6 gap-y-1 rounded-2xl px-4 py-4 transition-colors hover:bg-fill md:grid-cols-[minmax(0,1fr)_7rem_10rem_9rem_9rem]"
                        >
                            <span className="min-w-0">
                                <span className="line-clamp-2 text-[1.0625rem] font-semibold md:line-clamp-1">{p.name}</span>
                                <span className="num block text-sm text-ink-2">
                                    {t(`assetClasses.${p.assetClass}`)} · {t('invest.units', { quantity: fmt.quantity(p.quantity) })}
                                </span>
                            </span>
                            <span className="max-md:hidden">
                                <Spark values={prices} color={(p.unrealizedGain ?? 0) < 0 ? 'var(--down)' : 'var(--mark)'} width={110} height={34} zero={false} />
                            </span>
                            <span className="max-md:hidden">
                                <span className="num block text-sm text-ink-2">{p.weightPct == null ? '' : t('invest.weight', { pct: fmt.pct(p.weightPct) })}</span>
                                <span aria-hidden className="mt-1.5 block h-1.5 rounded-full bg-fill-2">
                                    <span className="block h-full rounded-full bg-mark" style={{ width: `${Math.min(100, p.weightPct ?? 0)}%` }} />
                                </span>
                            </span>
                            <span className="num text-right font-semibold max-md:col-start-2 max-md:row-start-1">{p.marketValue == null ? t('invest.noPrice') : fmt.money(p.marketValue)}</span>
                            <span className={cx('num text-right text-sm font-medium max-md:col-start-2', tone(p.unrealizedGain))}>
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

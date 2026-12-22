import { Fragment, useState } from 'react';
import { IconArrowDownLeft, IconArrowUpRight } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { useCompose } from '../../app/compose';
import type { Trade } from '../../types/investments';
import { monthOf, useFormat } from '../../utils/format';
import { cx } from '../../ui/cx';

const PAGE = 12;

/** Buys and sells, newest first; choosing one opens it. By month with the instruments' names, by year for a single one. */
export function TradeRows({ trades, names }: { trades: Trade[]; names?: Map<number, string> }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const compose = useCompose();
    const [limit, setLimit] = useState(PAGE);
    const shown = trades.slice(0, limit);
    return (
        <>
            <ol>
                {shown.map((trade, i) => {
                    const group = (date: string) => (names ? monthOf(date) : date.slice(0, 4));
                    const current = group(trade.date);
                    const first = i === 0 || group(shown[i - 1].date) !== current;
                    const cash = trade.side === 'BUY' ? -trade.cashAmount : trade.cashAmount;
                    return (
                        <Fragment key={trade.id}>
                            {first && <li className="px-3 pt-5 pb-1.5 text-sm font-semibold text-ink-2 first:pt-3">{names ? fmt.month(current) : current}</li>}
                            <li>
                                <button
                                    type="button"
                                    onClick={() => compose.open({ type: 'trade', edit: trade })}
                                    className="grid w-full grid-cols-[auto_1fr_auto] items-center gap-3.5 rounded-[1.125rem] px-3 py-2 text-left transition-colors hover:bg-fill"
                                >
                                    <span aria-hidden className={cx('grid size-11 place-items-center rounded-2xl', trade.side === 'BUY' ? 'bg-sun-wash text-sun-text' : 'bg-fill')}>
                                        {trade.side === 'BUY' ? <IconArrowDownLeft size={19} /> : <IconArrowUpRight size={19} />}
                                    </span>
                                    <span className="min-w-0">
                                        <span className="block truncate font-medium">{names ? names.get(trade.instrumentId) : t(`kinds.${trade.side}`)}</span>
                                        <span className="num block text-[0.8125rem] text-ink-2">
                                            {fmt.dayShort(trade.date)} · {names && `${t(`kinds.${trade.side}`)} · `}
                                            {fmt.quantity(trade.quantity)} × {fmt.price(trade.unitPrice, 'EUR')}
                                        </span>
                                    </span>
                                    <span className={cx('num font-semibold', cash > 0 && 'text-up')}>{fmt.tradeMoney(cash, true)}</span>
                                </button>
                            </li>
                        </Fragment>
                    );
                })}
            </ol>
            {trades.length > limit && (
                <button type="button" onClick={() => setLimit(limit + 48)} className="mx-3 my-2 h-10 text-sm font-semibold underline decoration-ink/25 decoration-2 underline-offset-4 hover:decoration-ink">
                    {t('invest.olderTrades', { count: trades.length - limit })}
                </button>
            )}
        </>
    );
}

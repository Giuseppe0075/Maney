import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { YearReturns } from '../../utils/returns';
import { tone, useFormat } from '../../utils/format';
import { cx } from '../../ui/cx';
import { useRoving } from '../../ui/roving';

/** A month at or beyond this return gets the full colour. */
const FULL = 0.06;

const fillOf = (rate: number) => `color-mix(in oklab, ${rate >= 0 ? 'var(--gain-cell)' : 'var(--loss-cell)'} ${Math.round(14 + Math.min(1, Math.abs(rate) / FULL) * 86)}%, var(--fill))`;

/** Every month's result: green for a gain, red for a loss, stronger as it grows. Years across on a phone, down on a laptop. */
export function ReturnsGrid({ years }: { years: YearReturns[] }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [read, setRead] = useState<{ year: string; month: number } | null>(null);
    const chosen = read && years.find(y => y.year === read.year)?.months[read.month];

    const months = years.flatMap(year => year.months.flatMap(m => m?.month ?? []));
    const roving = useRoving(months.reduce((last, m) => (m > last ? m : last), ''), month => months.includes(month));

    const cell = (year: YearReturns, i: number) => {
        const month = year.months[i];
        if (!month) return <td key={`${year.year}${i}`} />;
        return (
            <td key={month.month} className="p-0">
                <button
                    type="button"
                    {...roving.item(month.month)}
                    onPointerEnter={() => setRead({ year: year.year, month: i })}
                    onPointerLeave={() => setRead(null)}
                    onFocus={() => setRead({ year: year.year, month: i })}
                    onBlur={() => setRead(null)}
                    onClick={() => setRead({ year: year.year, month: i })}
                    aria-label={`${fmt.month(month.month)}: ${fmt.signedFraction(month.rate)}, ${fmt.signedMoney(month.gain)}`}
                    className="num h-11 w-full cursor-default rounded-xl text-[0.8125rem] font-semibold"
                    style={{ background: month.rate == null ? undefined : fillOf(month.rate) }}
                >
                    {fmt.signedNumber(month.rate == null ? null : month.rate * 100, 1)}
                </button>
            </td>
        );
    };
    const total = (year: YearReturns) => (
        <td key={`t${year.year}`} className={cx('num px-1 text-right text-sm font-semibold max-md:pt-2 max-md:text-center', tone(year.rate))}>
            {fmt.signedFraction(year.rate)}
        </td>
    );
    const monthName = (i: number) => fmt.monthName(i + 1).slice(0, 3);
    return (
        <div {...roving.group}>
            <p className="num mb-3 min-h-6 text-[0.9375rem] text-ink-2" aria-live="off">
                {chosen ? (
                    <>
                        {fmt.month(chosen.month)} <b className={cx('font-semibold', tone(chosen.gain))}>{fmt.signedMoney(chosen.gain)}</b>
                        {chosen.partial && ` · ${t('invest.returns.partial')}`}
                    </>
                ) : (
                    t('invest.returns.hint')
                )}
            </p>
            <table className="w-full table-fixed border-separate border-spacing-1 max-md:hidden">
                <thead>
                    <tr className="text-xs text-ink-2">
                        <th scope="col" className="w-14" aria-label={t('flows.year')} />
                        {Array.from({ length: 12 }, (_, i) => (
                            <th key={i} scope="col" className="pb-1 font-medium">
                                {monthName(i)}
                            </th>
                        ))}
                        <th scope="col" className="w-20 pb-1 text-right font-medium">
                            {t('flows.year')}
                        </th>
                    </tr>
                </thead>
                <tbody>
                    {years.map(year => (
                        <tr key={year.year}>
                            <th scope="row" className="num text-left text-sm font-semibold">
                                {year.year}
                            </th>
                            {year.months.map((_, i) => cell(year, i))}
                            {total(year)}
                        </tr>
                    ))}
                </tbody>
            </table>
            <table className="w-full table-fixed border-separate border-spacing-1 md:hidden">
                <thead>
                    <tr>
                        <th scope="col" className="w-11" aria-label={t('flows.month')} />
                        {years.slice(0, 5).map(year => (
                            <th key={year.year} scope="col" className="num pb-1 text-sm font-semibold">
                                {year.year}
                            </th>
                        ))}
                    </tr>
                </thead>
                <tbody>
                    {Array.from({ length: 12 }, (_, i) => (
                        <tr key={i}>
                            <th scope="row" className="text-left text-xs font-medium text-ink-2">
                                {monthName(i)}
                            </th>
                            {years.slice(0, 5).map(year => cell(year, i))}
                        </tr>
                    ))}
                    <tr>
                        <th scope="row" className="pt-2 text-left text-xs font-medium text-ink-2">
                            {t('flows.year')}
                        </th>
                        {years.slice(0, 5).map(total)}
                    </tr>
                </tbody>
            </table>
        </div>
    );
}

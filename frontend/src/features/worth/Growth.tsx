import { useTranslation } from 'react-i18next';
import { tone, useFormat } from '../../utils/format';
import type { YearGrowth } from '../../utils/story';
import { Swatch } from '../../ui/Section';

const COLORS = { saved: 'var(--cash)', markets: 'var(--invested)', other: 'var(--ink-2)' } as const;
const PARTS = ['saved', 'markets', 'other'] as const;
/** Below this a part is rounding, not a reason. */
const SOME = 1;

/** Each year's change of net worth and what made it: money kept, the investments' own gain, anything else. */
export function Growth({ years }: { years: YearGrowth[] }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const size = (year: YearGrowth) => PARTS.reduce((sum, part) => sum + Math.abs(year[part]), 0);
    const most = Math.max(1, ...years.map(size));
    return (
        <ol className="grid gap-7">
            {years.map(year => (
                <li key={year.year}>
                    <div className="flex items-baseline justify-between gap-4">
                        <h3 className="num text-lg font-semibold">
                            {year.year}
                            {year.from && <span className="ml-2 text-sm font-normal text-ink-2">{t('worth.growth.from', { month: fmt.month(year.from) })}</span>}
                        </h3>
                        <p className={`num text-lg font-semibold ${tone(year.total)}`}>{fmt.signedMoney(year.total)}</p>
                    </div>
                    <div aria-hidden className="mt-2.5 flex h-7 gap-0.5" style={{ width: `${(size(year) / most) * 100}%` }}>
                        {PARTS.filter(part => Math.abs(year[part]) >= SOME).map(part => (
                            <span
                                key={part}
                                className="min-w-1 rounded-md"
                                // A part that took money away is hatched: its length is what it cost.
                                style={{
                                    flexGrow: Math.abs(year[part]),
                                    background: year[part] < 0 ? `repeating-linear-gradient(-45deg, ${COLORS[part]} 0 3px, transparent 3px 7px)` : COLORS[part],
                                }}
                            />
                        ))}
                    </div>
                    <dl className="num mt-2.5 flex flex-wrap gap-x-6 gap-y-1 text-[0.9375rem]">
                        {PARTS.filter(part => part !== 'other' || Math.abs(year.other) >= SOME).map(part => (
                            <div key={part} className="flex items-center gap-2">
                                <dt className="flex items-center gap-2 text-ink-2">
                                    <Swatch color={COLORS[part]} />
                                    {t(`worth.growth.${part}`)}
                                </dt>
                                <dd className="font-medium">{fmt.signedMoney(year[part])}</dd>
                            </div>
                        ))}
                    </dl>
                </li>
            ))}
        </ol>
    );
}

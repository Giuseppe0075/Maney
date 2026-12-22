import { useTranslation } from 'react-i18next';
import type { PerformanceTotal } from '../../types/reports';
import { gainBreakdown } from '../../utils/analysis';
import { tone, useFormat } from '../../utils/format';
import { cx } from '../../ui/cx';

/** From the gain on paper to what would be left after tax. */
export function NetGain({ total }: { total: PerformanceTotal }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const gains = gainBreakdown(total);
    const negative = (value: number | null) => (value == null ? null : -value);
    const lines: { label: string; note?: string; value: number | null; strong?: boolean; sub?: boolean }[] = [
        { label: t('invest.net.open'), value: gains.unrealized },
        { label: t('invest.net.sold'), value: gains.realized },
        { label: t('analysis.gains.gross'), note: gains.fees > 0 ? t('invest.net.fees', { amount: fmt.money(gains.fees) }) : undefined, value: gains.gross, strong: true },
        ...(gains.taxesPaid !== 0 ? [{ label: t('analysis.gains.taxesPaid'), value: negative(gains.taxesPaid) }] : []),
        { label: t('analysis.gains.estimatedTax'), note: t('invest.net.ifSold'), value: negative(gains.estimatedTax) },
        { label: t('invest.net.left'), value: gains.net, strong: true },
    ];
    return (
        <>
            <dl>
                {lines.map(line => (
                    <div key={line.label} className={cx('flex items-baseline justify-between gap-4 py-2.5', line.strong ? 'border-t-2 border-ink font-semibold' : 'border-t border-line first:border-0')}>
                        <dt>
                            {line.label}
                            {line.note && <span className="block text-[0.8125rem] font-normal text-ink-2">{line.note}</span>}
                        </dt>
                        <dd className={cx('num shrink-0', line.strong && cx('text-lg', tone(line.value)))}>{fmt.signedMoney(line.value)}</dd>
                    </div>
                ))}
            </dl>
            {gains.offsettableLosses > 0 && <p className="mt-3 text-sm text-ink-2">{t('invest.net.losses', { amount: fmt.money(gains.offsettableLosses), credit: fmt.money(gains.lossTaxCredit) })}</p>}
        </>
    );
}

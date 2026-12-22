import { motion } from 'motion/react';
import { useTranslation } from 'react-i18next';
import type { Bridge } from '../../utils/story';
import { tone, useFormat } from '../../utils/format';
import { cx } from '../../ui/cx';

interface Step {
    key: 'start' | 'income' | 'expense' | 'markets' | 'other' | 'end';
    label: string;
    note?: string;
    from: number;
    to: number;
    color: string;
    text: string;
    strong?: boolean;
    className?: string;
}

/** From one net worth to the other, a step at a time: what came in, what went out, what the markets did. */
export function ChangeBridge({ bridge }: { bridge: Bridge }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const afterIncome = bridge.start + bridge.income;
    const afterExpense = afterIncome + bridge.expense;
    const afterMarkets = afterExpense + bridge.markets;
    // Half a cent: what is left is rounding, not a change.
    const showOther = Math.abs(bridge.other) >= 0.005;
    const steps: Step[] = [
        { key: 'start', label: fmt.month(bridge.from.month), from: 0, to: bridge.start, color: 'var(--ink-2)', text: fmt.money(bridge.start), strong: true },
        { key: 'income', label: t('today.bridge.income'), from: bridge.start, to: afterIncome, color: 'var(--in)', text: fmt.signedMoney(bridge.income) },
        { key: 'expense', label: t('today.bridge.expense'), from: afterIncome, to: afterExpense, color: 'var(--out)', text: fmt.signedMoney(bridge.expense) },
        {
            key: 'markets',
            label: t('today.bridge.markets'),
            note: t('today.bridge.marketsNote'),
            from: afterExpense,
            to: afterMarkets,
            color: bridge.markets >= 0 ? 'var(--up)' : 'var(--down)',
            text: fmt.signedMoney(bridge.markets),
            className: tone(bridge.markets),
        },
        ...(showOther
            ? [{ key: 'other' as const, label: t('today.bridge.other'), note: t('today.bridge.otherNote'), from: afterMarkets, to: bridge.end, color: 'var(--ink-2)', text: fmt.signedMoney(bridge.other) }]
            : []),
        { key: 'end', label: t('today.bridge.end'), from: 0, to: bridge.end, color: 'var(--ink)', text: fmt.money(bridge.end), strong: true },
    ];
    const low = Math.min(0, ...steps.map(s => Math.min(s.from, s.to)));
    const high = Math.max(...steps.map(s => Math.max(s.from, s.to)), 1);
    const share = (value: number) => ((value - low) / (high - low)) * 100;

    return (
        <ol className="grid gap-4">
            {steps.map(step => {
                const left = share(Math.min(step.from, step.to));
                const size = Math.max(0.5, share(Math.max(step.from, step.to)) - left);
                return (
                    <li key={step.key} className="grid grid-cols-[1fr_auto] items-center gap-x-4 gap-y-1.5 md:grid-cols-[11rem_1fr_9rem]">
                        <span className={cx('text-[0.9375rem]', step.strong ? 'font-semibold' : 'font-medium')}>
                            {step.label}
                            {step.note && <span className="block text-[0.8125rem] font-normal text-ink-2">{step.note}</span>}
                        </span>
                        <span aria-hidden className="relative h-5 max-md:order-3 max-md:col-span-2 md:h-8">
                            <motion.span
                                className="absolute inset-y-0 rounded-md"
                                style={{ background: step.color }}
                                initial={false}
                                animate={{ left: `${left}%`, width: `${size}%` }}
                                transition={{ type: 'spring', stiffness: 260, damping: 34 }}
                            />
                        </span>
                        <span className={cx('num text-right text-[0.9375rem]', step.strong ? 'font-semibold' : 'font-medium', step.className)}>{step.text}</span>
                    </li>
                );
            })}
        </ol>
    );
}

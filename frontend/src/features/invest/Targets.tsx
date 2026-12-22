import { useDeferredValue, useState } from 'react';
import { motion } from 'motion/react';
import { useTranslation } from 'react-i18next';
import { useAllocation, useTargets } from '../../data/queries';
import { MONEY_DECIMALS, useFormat } from '../../utils/format';
import { allocationLabel } from '../../utils/planning';
import { Button } from '../../ui/Button';
import { TextField } from '../../ui/Field';
import { Section } from '../../ui/Section';
import { Sheet } from '../../ui/Sheet';
import { Empty, LoadingRows } from '../../ui/States';
import { positive } from '../formTools';
import { TargetsEditor } from './TargetsEditor';

/** The mix today against the mix wanted, and how a new sum would be split to get closer. Arithmetic, not advice. */
export function Targets() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [text, setText] = useState('');
    const amount = positive(useDeferredValue(text), fmt.locale, MONEY_DECIMALS).value;
    const { data: allocation } = useAllocation(amount);
    const { data: targets } = useTargets();
    const [editing, setEditing] = useState(false);
    const items = (allocation?.items ?? []).filter(i => i.targetPct != null || i.value > 0);
    const has = targets != null && targets.targets.length > 0;
    const top = Math.max(1, ...items.flatMap(i => [i.currentPct ?? 0, i.targetPct ?? 0, i.afterPct ?? 0]));
    const split = amount != null && allocation?.contributionAmount != null;

    return (
        <Section
            card="all"
            title={t('invest.targets.title')}
            note={has ? t('invest.targets.note') : undefined}
            action={
                targets && (
                    <Button size="sm" onClick={() => setEditing(true)}>
                        {t(has ? 'allocation.editTargets' : 'allocation.setTargets')}
                    </Button>
                )
            }
        >
            {!allocation || !targets ? (
                <LoadingRows rows={3} />
            ) : !has ? (
                <Empty title={t('allocation.noTargets')}>{t('allocation.noTargetsHint')}</Empty>
            ) : (
                <>
                    <ul className="grid gap-5">
                        {items.map(item => {
                            const shown = split ? item.afterPct : item.currentPct;
                            return (
                                <li key={item.key}>
                                    <div className="mb-2 flex items-baseline justify-between gap-4">
                                        <span className="font-semibold">{allocationLabel(item, t)}</span>
                                        <span className="num text-sm">
                                            <b className="text-base font-semibold">{fmt.pct(shown)}</b> <span className="text-ink-2">{item.targetPct == null ? t('allocation.noTarget') : t('invest.targets.of', { pct: fmt.pct(item.targetPct) })}</span>
                                        </span>
                                    </div>
                                    <div aria-hidden className="relative h-4 rounded-full bg-fill">
                                        <motion.div className="h-full rounded-full bg-sun" initial={false} animate={{ width: `${((shown ?? 0) / top) * 100}%` }} transition={{ type: 'spring', stiffness: 220, damping: 32 }} />
                                        {item.targetPct != null && <span className="absolute -top-1 h-6 w-[3px] -translate-x-1/2 rounded-full bg-ink outline-2 outline-raised" style={{ left: `${(item.targetPct / top) * 100}%` }} />}
                                    </div>
                                    {split && item.contribution != null && item.contribution > 0 && <p className="num mt-1.5 text-sm font-medium text-up">{fmt.signedMoney(item.contribution)}</p>}
                                </li>
                            );
                        })}
                    </ul>
                    <TextField
                        className="mt-7 max-w-xs"
                        label={t('invest.targets.split')}
                        hint={
                            allocation.liquidity.available != null && allocation.liquidity.available > 0
                                ? t('invest.targets.available', { amount: fmt.money(allocation.liquidity.available), target: fmt.money(allocation.liquidity.target) })
                                : t('invest.targets.splitHint')
                        }
                        inputMode="decimal"
                        autoComplete="off"
                        suffix="€"
                        placeholder={fmt.locale === 'it-IT' ? '500' : '500'}
                        value={text}
                        onChange={setText}
                    />
                </>
            )}
            <Sheet open={editing} onClose={() => setEditing(false)} title={t('allocation.editor.title')}>
                {targets && <TargetsEditor targets={targets} onDone={() => setEditing(false)} />}
            </Sheet>
        </Section>
    );
}

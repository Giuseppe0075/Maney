import { IconRepeat } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { useCompose } from '../../app/compose';
import { useCategoryIndex, useRecurring } from '../../data/queries';
import { categoryEmoji } from '../../utils/categories';
import type { FixedCost } from '../../utils/flows';
import { today, useFormat } from '../../utils/format';
import { templateFromTransaction } from '../../utils/planning';
import { Button } from '../../ui/Button';

/** Payments found repeating every month, with the option to have Maney propose them. */
export function FixedCosts({ costs }: { costs: FixedCost[] }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const compose = useCompose();
    const index = useCategoryIndex();
    const { data: recurring } = useRecurring();
    const known = new Set((recurring ?? []).flatMap(r => [r.name.toLowerCase(), r.note?.toLowerCase()]));
    return (
        <ul>
            {costs.map(cost => (
                <li key={cost.note} className="flex items-center gap-3 border-b border-line py-2.5 last:border-0">
                    <span aria-hidden className="grid size-9 shrink-0 place-items-center rounded-full bg-fill">
                        {categoryEmoji(cost.categoryId == null ? undefined : index.get(cost.categoryId)) ?? '·'}
                    </span>
                    <span className="min-w-0 flex-1">
                        <span className="block truncate font-semibold">{cost.note}</span>
                        <span className="block text-[0.8125rem] text-ink-2">{t(cost.nextOn < today() ? 'flows.fixed.late' : 'flows.fixed.next', { date: fmt.dayShort(cost.nextOn) })}</span>
                    </span>
                    <span className="num text-right font-semibold">{t(cost.steady ? 'flows.fixed.exact' : 'flows.fixed.about', { amount: fmt.money(cost.average) })}</span>
                    {known.has(cost.note.toLowerCase()) ? (
                        <span className="w-10 text-center text-ink-2" title={t('flows.fixed.known')}>
                            <IconRepeat size={17} className="mx-auto" aria-label={t('flows.fixed.known')} />
                        </span>
                    ) : (
                        <Button
                            size="sm"
                            variant="ghost"
                            className="w-10 px-0"
                            aria-label={t('flows.fixed.make', { name: cost.note })}
                            title={t('flows.fixed.make', { name: cost.note })}
                            onClick={() => {
                                const draft = templateFromTransaction(cost.last, cost.note, today());
                                if (draft) compose.open({ type: 'recurring', draft, draftFrom: cost.lastOn });
                            }}
                        >
                            +
                        </Button>
                    )}
                </li>
            ))}
        </ul>
    );
}

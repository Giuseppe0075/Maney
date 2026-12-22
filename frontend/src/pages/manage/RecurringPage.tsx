import { useMemo, useState } from 'react';
import { IconPencil, IconPlayerPause, IconPlayerPlay, IconPlus, IconTrash } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { recurringApi } from '../../api/recurring';
import { useCompose } from '../../app/compose';
import { useAccounts, useAllMovements, useCategoryIndex, useRecurring } from '../../data/queries';
import { useAction } from '../../data/useAction';
import { useApiError } from '../../data/useApiError';
import { FixedCosts } from '../../features/flows/FixedCosts';
import { Frame } from '../../features/manage/Frame';
import type { RecurringTemplate } from '../../types/planning';
import { categoryEmoji } from '../../utils/categories';
import { fixedCosts } from '../../utils/flows';
import { addDays, addMonths, monthOf, today, useFormat } from '../../utils/format';
import { describeSchedule, requestOf, signedRecurringAmount } from '../../utils/planning';
import { monthlyCommitment, upcoming } from '../../utils/upcoming';
import { Button } from '../../ui/Button';
import { confirm } from '../../ui/confirm';
import { cx } from '../../ui/cx';
import { Menu } from '../../ui/Menu';
import { Section } from '../../ui/Section';
import { Empty, LoadError, LoadingRows } from '../../ui/States';

const AHEAD_DAYS = 45;

/** What repeats by itself: the list, the next dates, and payments found repeating that aren't in it yet. */
export function RecurringPage() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const compose = useCompose();
    const showError = useApiError();
    const action = useAction();
    const index = useCategoryIndex();
    const [now] = useState(today);
    const { data: accounts } = useAccounts();
    const { data, error, refetch } = useRecurring();
    const recent = useAllMovements(`${addMonths(monthOf(now), -6)}-01`, now);
    const next = useMemo(() => upcoming(data ?? [], now, addDays(now, AHEAD_DAYS)), [data, now]);
    const commitment = monthlyCommitment(data ?? []);
    const suggestions = useMemo(() => {
        const names = new Set((data ?? []).flatMap(x => [x.name.toLowerCase(), x.note?.toLowerCase()]));
        return fixedCosts(recent.data ?? [], now).filter(cost => !names.has(cost.note.toLowerCase()));
    }, [data, recent.data, now]);

    const toggle = (template: RecurringTemplate) =>
        void action.run(() => recurringApi.update(template.id, { ...requestOf(template), active: !template.active }), t(template.active ? 'recurring.pausedDone' : 'recurring.resumedDone', { name: template.name }));
    const remove = async (template: RecurringTemplate) => {
        if (await confirm({ title: t('recurring.deleteTitle'), message: t('recurring.deleteConfirm', { name: template.name }), action: t('common.delete'), danger: true })) {
            await action.run(() => recurringApi.delete(template.id), t('recurring.deleted'));
        }
    };
    const signed = (template: Pick<RecurringTemplate, 'kind' | 'amount' | 'currency'>) => {
        const amount = signedRecurringAmount(template.kind, template.amount);
        return amount == null ? fmt.money(template.amount, template.currency) : fmt.signedMoney(amount, template.currency);
    };

    return (
        <Frame
            place="recurring"
            note={commitment.income + commitment.expense > 0 ? t('manage.recurring.commitment', { expense: fmt.money(commitment.expense), income: fmt.money(commitment.income) }) : t('recurring.emptyHint')}
            action={
                <Button variant="solid" onClick={() => compose.open({ type: 'recurring' })}>
                    <IconPlus size={18} />
                    {t('recurring.add')}
                </Button>
            }
        >
            <div className="grid gap-14">
                {error && !data ? (
                    <LoadError message={showError(error) ?? ''} onRetry={() => void refetch()} />
                ) : !data ? (
                    <LoadingRows />
                ) : data.length === 0 ? (
                    suggestions.length === 0 && <Empty title={t('recurring.empty')} />
                ) : (
                    <ul>
                        {data.map(template => {
                            const info = template.categoryId == null ? undefined : index.get(template.categoryId);
                            const state = !template.nextDueOn ? t('recurring.finished') : !template.active ? t('recurring.paused') : t('recurring.next', { date: fmt.dayShort(template.nextDueOn) });
                            const account = accounts?.find(a => a.id === template.accountId)?.name;
                            return (
                                <li key={template.id} className={cx('flex items-center gap-3.5 border-b border-line py-3.5 last:border-0', !template.active && 'text-ink-2')}>
                                    <span aria-hidden className="grid size-11 shrink-0 place-items-center rounded-full bg-fill text-xl">
                                        {categoryEmoji(info) ?? '·'}
                                    </span>
                                    <button type="button" className="min-w-0 flex-1 rounded-lg text-left" onClick={() => compose.open({ type: 'recurring', edit: template })}>
                                        <span className="block truncate text-[1.0625rem] font-semibold">{template.name}</span>
                                        <span className="line-clamp-2 text-sm text-ink-2">{[state, describeSchedule(template, t, fmt), account, template.autoPost ? t('recurring.autoPost') : null].filter(Boolean).join(' · ')}</span>
                                    </button>
                                    <span className={cx('num font-semibold', template.kind === 'INCOME' && template.active && 'text-up')}>{signed(template)}</span>
                                    <Menu
                                        label={t('recurring.actionsFor', { name: template.name })}
                                        actions={[
                                            { label: t('common.edit'), icon: <IconPencil size={17} />, onClick: () => compose.open({ type: 'recurring', edit: template }) },
                                            {
                                                label: t(template.active ? 'manage.recurring.pause' : 'manage.recurring.resume'),
                                                icon: template.active ? <IconPlayerPause size={17} /> : <IconPlayerPlay size={17} />,
                                                onClick: () => toggle(template),
                                            },
                                            { label: t('common.delete'), icon: <IconTrash size={17} />, danger: true, onClick: () => void remove(template) },
                                        ]}
                                    />
                                </li>
                            );
                        })}
                    </ul>
                )}
                {next.length > 0 && (
                    <Section title={t('manage.recurring.upcoming')} note={t('manage.recurring.upcomingNote', { count: AHEAD_DAYS })}>
                        <ol className="border-l-2 border-line pl-5">
                            {next.map(({ template, date }) => (
                                <li key={`${template.id}${date}`} className="relative flex items-baseline gap-4 py-2">
                                    <span aria-hidden className={cx('absolute top-4 -left-[1.6875rem] size-3 rounded-full outline-3 outline-bg', template.kind === 'INCOME' ? 'bg-in' : template.kind === 'EXPENSE' ? 'bg-out' : 'bg-ink-2')} />
                                    <span className="num w-16 shrink-0 text-sm text-ink-2">{fmt.dayShort(date)}</span>
                                    <span className="min-w-0 flex-1 truncate font-medium">{template.name}</span>
                                    <span className="num font-semibold">{signed(template)}</span>
                                </li>
                            ))}
                        </ol>
                    </Section>
                )}
                {suggestions.length > 0 && (
                    <Section title={t('manage.recurring.found')} note={t('manage.recurring.foundNote')}>
                        <FixedCosts costs={suggestions} />
                    </Section>
                )}
            </div>
        </Frame>
    );
}

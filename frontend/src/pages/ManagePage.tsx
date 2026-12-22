import { useState } from 'react';
import { Link } from 'react-router-dom';
import { IconArrowRight } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { useAccounts, useAssets, useBudgetProgress, useCategories, useImports, useInstruments, useRecurring, useRules } from '../data/queries';
import { useSession } from '../data/session';
import { Inbox } from '../features/manage/Inbox';
import { GROUPS, PLACE_ICONS, pathOf, type Place } from '../features/manage/places';
import { monthOf, today, useFormat } from '../utils/format';

/** Everything that is set up rather than looked at, each place with its state in a line. */
export function ManagePage() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { user } = useSession();
    const [month] = useState(() => monthOf(today()));
    const { data: accounts } = useAccounts();
    const { data: assets } = useAssets();
    const { data: recurring } = useRecurring();
    const { data: budgets } = useBudgetProgress(month);
    const { data: imports } = useImports();
    const { data: categories } = useCategories();
    const { data: rules } = useRules();
    const { data: instruments } = useInstruments();

    const waiting = imports?.filter(i => i.status === 'REVIEW').length ?? 0;
    const over = budgets?.budgets.filter(b => b.status === 'OVER').length ?? 0;
    const open = accounts?.filter(a => !a.archived);
    const count = (list: unknown[] | undefined, key: 'assets' | 'instruments' | 'categories' | 'rules' | 'recurring') => (list ? t(`manage.${key}.state`, { count: list.length }) : ' ');
    const states: Record<Place, string> = {
        accounts: open ? t('manage.accounts.state', { count: open.length }) : ' ',
        assets: count(assets?.illiquidAssets, 'assets'),
        instruments: count(instruments, 'instruments'),
        budgets: budgets ? (over > 0 ? t('manage.budgets.over', { count: over }) : t('manage.budgets.state', { count: budgets.budgets.length })) : ' ',
        recurring: count(recurring, 'recurring'),
        import: imports ? (waiting > 0 ? t('manage.import.waiting', { count: waiting }) : t('manage.import.state')) : ' ',
        history: t('manage.history.state'),
        categories: count(categories, 'categories'),
        rules: count(rules, 'rules'),
        settings: user.username,
    };
    const eur = open?.filter(a => a.currency === 'EUR').reduce((sum, a) => sum + a.balance, 0);

    return (
        <>
            <div className="bg-stage">
                <div className="page pt-6 pb-10 md:pt-12 md:pb-14">
                    <h1 className="display text-[clamp(2.5rem,9vw,4.75rem)]">{t('shell.rooms.manage')}</h1>
                    <p className="stage-2 mt-3 max-w-prose text-lg">{t('manage.intro')}</p>
                </div>
            </div>
            <div className="page grid gap-x-16 gap-y-12 pt-10 md:grid-cols-2 md:pt-14">
                <div className="empty:hidden md:col-span-2">
                    <Inbox />
                </div>
                {GROUPS.map(group => (
                    <section key={group.key} className="min-w-0">
                        <h2 className="title mb-3 text-2xl">{t(`manage.groups.${group.key}`)}</h2>
                        <ul>
                            {group.places.map(place => {
                                const Icon = PLACE_ICONS[place];
                                const alert = (place === 'import' && waiting > 0) || (place === 'budgets' && over > 0);
                                return (
                                    <li key={place} className="border-b border-line last:border-0">
                                        <Link to={pathOf(place)} viewTransition className="group -mx-3 flex items-center gap-4 rounded-2xl px-3 py-3.5 transition-colors hover:bg-fill">
                                            <span className="grid size-11 shrink-0 place-items-center rounded-full bg-fill transition-colors group-hover:bg-fill-2">
                                                <Icon size={21} />
                                            </span>
                                            <span className="min-w-0 flex-1">
                                                <span className="block text-[1.0625rem] font-semibold">{t(`manage.${place}.title`)}</span>
                                                <span className="flex items-center gap-1.5 text-sm text-ink-2">
                                                    {alert && <span aria-hidden className="size-2 rounded-full bg-out" />}
                                                    <span className="truncate">{states[place]}</span>
                                                </span>
                                            </span>
                                            {place === 'accounts' && eur != null && <span className="num font-semibold">{fmt.money(eur)}</span>}
                                            <IconArrowRight size={18} className="shrink-0 text-ink-2 transition-transform group-hover:translate-x-1" />
                                        </Link>
                                    </li>
                                );
                            })}
                        </ul>
                    </section>
                ))}
            </div>
        </>
    );
}

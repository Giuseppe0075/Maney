import { useMemo, useState, type ReactNode } from 'react';
import { Dialog } from '@base-ui/react/dialog';
import {
    IconArrowRight,
    IconBuildingBank,
    IconCategory,
    IconChartLine,
    IconCornerDownLeft,
    IconEye,
    IconFileImport,
    IconPlus,
    IconReceipt,
    IconSearch,
} from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { useNavigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { transactionsApi } from '../api/transactions';
import { useCompose } from '../app/compose';
import { PATHS } from '../app/paths';
import { useAccounts, useCategories, useCategoryIndex, useHoldings } from '../data/queries';
import { visibleNote } from '../types/ledger';
import { categoryEmoji, withEmoji } from '../utils/categories';
import { today, useFormat } from '../utils/format';
import { amountsHidden, setAmountsHidden } from '../utils/hideAmounts';
import { parseQuickEntry } from '../utils/quickEntry';
import { cx } from '../ui/cx';

interface Item {
    key: string;
    icon: ReactNode;
    label: string;
    detail?: string;
    run: () => void;
}

const MIN_SEARCH = 2;

/**
 * Search and commands in one box: pages, accounts, categories, positions and movements, and a movement written on one
 * line ("12,50 pizza ieri") that opens the form already filled in.
 */
export function Palette({ open, onClose }: { open: boolean; onClose: () => void }) {
    const { t } = useTranslation();
    return (
        <Dialog.Root open={open} onOpenChange={next => !next && onClose()}>
            <Dialog.Portal>
                <Dialog.Backdrop className="sheet-backdrop" />
                <Dialog.Popup className="pop fixed top-[max(0.75rem,env(safe-area-inset-top))] left-1/2 z-70 w-[min(38rem,calc(100vw-1.5rem))] -translate-x-1/2 overflow-hidden rounded-3xl md:top-[14vh]">
                    <Dialog.Title className="sr-only">{t('shell.search')}</Dialog.Title>
                    <PaletteBody onClose={onClose} />
                </Dialog.Popup>
            </Dialog.Portal>
        </Dialog.Root>
    );
}

function PaletteBody({ onClose }: { onClose: () => void }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const navigate = useNavigate();
    const compose = useCompose();
    const { data: accounts } = useAccounts();
    const { data: categories } = useCategories();
    const { data: holdings } = useHoldings();
    const categoryIndex = useCategoryIndex();
    const [text, setText] = useState('');
    const [active, setActive] = useState(0);
    const query = text.trim();
    const search = query.toLowerCase();
    const { data: found } = useQuery({
        queryKey: ['movements', 'palette', query],
        queryFn: () => transactionsApi.list({ q: query, size: 6 }),
        enabled: query.length >= MIN_SEARCH,
        placeholderData: previous => previous,
    });

    const groups = useMemo(() => {
        const go = (to: string) => () => {
            onClose();
            navigate(to, { viewTransition: true });
        };
        const matches = (label: string) => label.toLowerCase().includes(search);
        const list: { title: string; items: Item[] }[] = [];

        const entry = parseQuickEntry(text, fmt.locale, today());
        if (entry) {
            list.push({
                title: t('palette.write'),
                items: [
                    {
                        key: 'entry',
                        icon: <IconPlus size={18} />,
                        label: `${t(`kinds.${entry.kind}`)} · ${fmt.money(entry.amount)}${entry.note ? ` · ${entry.note}` : ''}`,
                        detail: fmt.dayShort(entry.date),
                        run: () => {
                            onClose();
                            compose.open({ type: 'movement', ...entry });
                        },
                    },
                ],
            });
        }

        const commands: Item[] = [
            { key: 'new', icon: <IconPlus size={18} />, label: t('quickAdd.title'), detail: 'N', run: () => { onClose(); compose.open(); } },
            { key: 'trade', icon: <IconChartLine size={18} />, label: t('invest.newTrade'), run: () => { onClose(); compose.open({ type: 'trade' }); } },
            { key: 'import', icon: <IconFileImport size={18} />, label: t('manage.import.title'), run: go(PATHS.import) },
            { key: 'hide', icon: <IconEye size={18} />, label: t(amountsHidden() ? 'hideAmounts.show' : 'hideAmounts.hide'), run: () => { onClose(); setAmountsHidden(!amountsHidden()); } },
        ].filter(item => matches(item.label));
        const pages: Item[] = [
            { label: t('shell.rooms.today'), to: PATHS.today },
            { label: t('shell.rooms.flows'), to: PATHS.flows },
            { label: t('shell.rooms.invest'), to: PATHS.invest },
            { label: t('manage.accounts.title'), to: PATHS.accounts },
            { label: t('manage.recurring.title'), to: PATHS.recurring },
            { label: t('manage.budgets.title'), to: PATHS.budgets },
            { label: t('manage.categories.title'), to: PATHS.categories },
            { label: t('manage.rules.title'), to: PATHS.rules },
            { label: t('manage.instruments.title'), to: PATHS.instruments },
            { label: t('manage.assets.title'), to: PATHS.assets },
            { label: t('manage.settings.title'), to: PATHS.settings },
        ]
            .filter(page => matches(page.label))
            .map(page => ({ key: page.to, icon: <IconArrowRight size={18} />, label: page.label, run: go(page.to) }));

        if (query === '') {
            list.push({ title: t('palette.commands'), items: commands }, { title: t('palette.pages'), items: pages });
            return list;
        }
        list.push({
            title: t('palette.movements'),
            items: (found?.items ?? []).map(tx => {
                const info = tx.categoryId == null ? undefined : categoryIndex.get(tx.categoryId);
                const emoji = categoryEmoji(info);
                return {
                    key: `tx${tx.id}`,
                    icon: emoji ? <span aria-hidden>{emoji}</span> : <IconReceipt size={18} />,
                    label: visibleNote(tx) ?? info?.category.name ?? t(`kinds.${tx.kind}`),
                    detail: `${fmt.date(tx.date)} · ${fmt.money(tx.amount, tx.currency)}`,
                    run: go(`${PATHS.flows}?p=${tx.date.slice(0, 7)}&q=${encodeURIComponent(query)}`),
                };
            }),
        });
        list.push({
            title: t('palette.places'),
            items: [
                ...(holdings?.positions ?? [])
                    .filter(p => matches(p.name) || matches(p.isin) || (p.symbol != null && matches(p.symbol)))
                    .map(p => ({ key: `i${p.instrumentId}`, icon: <IconChartLine size={18} />, label: p.name, detail: fmt.money(p.marketValue), run: go(`${PATHS.invest}/${p.instrumentId}`) })),
                ...(accounts ?? [])
                    .filter(a => matches(a.name))
                    .map(a => ({ key: `a${a.id}`, icon: <IconBuildingBank size={18} />, label: a.name, detail: fmt.money(a.balance, a.currency), run: go(`${PATHS.flows}?account=${a.id}`) })),
                ...(categories ?? [])
                    .filter(c => matches(c.name))
                    .map(c => ({ key: `c${c.id}`, icon: <IconCategory size={18} />, label: withEmoji(c), run: go(`${PATHS.flows}?category=${c.id}`) })),
            ].slice(0, 6),
        });
        list.push({ title: t('palette.commands'), items: [...commands, ...pages].slice(0, 6) });
        return list.filter(group => group.items.length > 0);
    }, [text, query, search, fmt, t, found, holdings, accounts, categories, categoryIndex, compose, navigate, onClose]);

    const flat = groups.flatMap(group => group.items);
    const current = Math.min(active, flat.length - 1);
    let position = -1;
    return (
        <>
            <div className="flex items-center gap-3 border-b border-line px-5">
                <IconSearch size={20} className="shrink-0 text-ink-2" />
                <input
                    autoFocus
                    role="combobox"
                    aria-expanded
                    aria-controls="palette-list"
                    aria-activedescendant={current >= 0 ? `palette-${current}` : undefined}
                    aria-label={t('shell.search')}
                    placeholder={t('palette.placeholder')}
                    value={text}
                    onChange={event => {
                        setText(event.currentTarget.value);
                        setActive(0);
                    }}
                    onKeyDown={event => {
                        if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
                            event.preventDefault();
                            const next = (current + (event.key === 'ArrowDown' ? 1 : -1) + flat.length) % Math.max(1, flat.length);
                            setActive(next);
                            document.getElementById(`palette-${next}`)?.scrollIntoView({ block: 'nearest' });
                        } else if (event.key === 'Enter') {
                            event.preventDefault();
                            flat[current]?.run();
                        }
                    }}
                    className="h-15 w-full bg-transparent text-[1.0625rem] outline-none placeholder:text-ink-2"
                />
            </div>
            <div id="palette-list" role="listbox" aria-label={t('shell.search')} className="max-h-[min(26rem,60dvh)] overflow-y-auto p-2">
                {flat.length === 0 && <p className="px-4 py-6 text-center text-sm text-ink-2">{t('ui.noMatch')}</p>}
                {groups.map(group => (
                    <div key={group.title} role="group" aria-label={group.title}>
                        <p className="px-3 pt-2.5 pb-1 text-xs font-semibold text-ink-2">{group.title}</p>
                        {group.items.map(item => {
                            position++;
                            const index = position;
                            return (
                                <div
                                    key={item.key}
                                    id={`palette-${index}`}
                                    role="option"
                                    aria-selected={index === current}
                                    onClick={item.run}
                                    onPointerMove={() => index !== current && setActive(index)}
                                    className={cx('flex min-h-11 items-center gap-3 rounded-xl px-3 text-[0.9375rem]', index === current && 'bg-fill')}
                                >
                                    <span className="grid w-5 shrink-0 place-items-center text-ink-2">{item.icon}</span>
                                    <span className="min-w-0 flex-1 truncate font-medium">{item.label}</span>
                                    {item.detail && <span className="num shrink-0 text-sm text-ink-2">{item.detail}</span>}
                                    {index === current && <IconCornerDownLeft size={15} className="shrink-0 text-ink-2 max-md:hidden" />}
                                </div>
                            );
                        })}
                    </div>
                ))}
            </div>
        </>
    );
}

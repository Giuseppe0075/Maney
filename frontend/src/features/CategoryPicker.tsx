import { useState, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import type { Category } from '../types/ledger';
import { indexCategories } from '../utils/categories';
import { cx } from '../ui/cx';

const SHOWN = 8;

interface Props {
    categories: Category[];
    /** Uses of each category, to put the usual ones first. */
    usage: Record<number, number>;
    value: number | null;
    onChange: (id: number | null) => void;
    error?: string;
    /** Shown next to the label, e.g. where the suggestion came from. */
    beside?: ReactNode;
}

/** Categories as chips, the most used first; choosing one with subcategories shows them underneath. Choosing it again clears. */
export function CategoryPicker({ categories, usage, value, onChange, error, beside }: Props) {
    const { t } = useTranslation();
    const [all, setAll] = useState(false);
    const selected = value == null ? undefined : indexCategories(categories).get(value);
    const top = selected?.parent ?? selected?.category;
    const ranked = [...categories].sort((a, b) => (usage[b.id] ?? 0) - (usage[a.id] ?? 0) || a.name.localeCompare(b.name));
    const shown = all ? ranked : ranked.slice(0, SHOWN);
    if (top && !shown.some(c => c.id === top.id)) shown.push(top);

    const chip = (id: number, label: string, emoji: string | null, active: boolean, onClick: () => void) => (
        <button
            key={id}
            type="button"
            aria-pressed={active}
            onClick={onClick}
            className={cx(
                'inline-flex h-10 items-center gap-1.5 rounded-full px-3.5 text-sm font-semibold transition-colors',
                active ? 'bg-ink text-bg' : 'bg-fill hover:bg-fill-2',
            )}
        >
            {emoji && <span aria-hidden>{emoji}</span>}
            {label}
        </button>
    );

    return (
        <fieldset>
            <legend className="mb-2 flex items-center gap-2 text-sm font-semibold">
                {t('quickAdd.category')} {beside}
            </legend>
            <div className="flex flex-wrap gap-1.5">
                {shown.map(c => chip(c.id, c.name, c.emoji, top?.id === c.id, () => onChange(top?.id === c.id ? null : c.id)))}
                {ranked.length > SHOWN && (
                    <button type="button" aria-expanded={all} onClick={() => setAll(!all)} className="h-10 rounded-full px-3 text-sm font-semibold text-ink-2 hover:text-ink">
                        {all ? t('quickAdd.fewerCategories') : t('quickAdd.allCategories', { count: ranked.length })}
                    </button>
                )}
            </div>
            {top && top.children.length > 0 && (
                <div role="group" aria-label={t('quickAdd.subcategories', { name: top.name })} className="mt-2 flex flex-wrap gap-1.5 border-l-2 border-line pl-3">
                    {top.children.map(c => chip(c.id, c.name, c.emoji, value === c.id, () => onChange(value === c.id ? top.id : c.id)))}
                </div>
            )}
            {error && <p className="mt-1.5 text-sm font-medium text-down">{error}</p>}
        </fieldset>
    );
}

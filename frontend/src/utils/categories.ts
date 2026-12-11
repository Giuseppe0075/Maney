import type { Category } from '../types/ledger';

export interface CategoryInfo {
    category: Category;
    /** The top-level category of a subcategory; null for a top-level one. */
    parent: Category | null;
}

/** Every category (top-level and sub) by id. */
export function indexCategories(tree: Category[] | null): Map<number, CategoryInfo> {
    const index = new Map<number, CategoryInfo>();
    for (const top of tree ?? []) {
        index.set(top.id, { category: top, parent: null });
        for (const child of top.children) index.set(child.id, { category: child, parent: top });
    }
    return index;
}

/** "🛒 Spesa" — the emoji is optional. */
export const withEmoji = (category: Pick<Category, 'name' | 'emoji'>) =>
    category.emoji ? `${category.emoji} ${category.name}` : category.name;

/** "Casa › Bollette" for a subcategory, "Casa" for a top-level one (no emoji). */
export const categoryPath = (info: CategoryInfo) =>
    info.parent ? `${info.parent.name} › ${info.category.name}` : info.category.name;

/** The emoji to show for a category: its own, else its parent's. */
export const categoryEmoji = (info: CategoryInfo | undefined) => info?.category.emoji ?? info?.parent?.emoji ?? null;

/** Options for a category select: top-level categories, each followed by its subcategories. */
export function categoryOptions(tree: Category[] | null): { value: string; label: string }[] {
    const options: { value: string; label: string }[] = [];
    for (const top of tree ?? []) {
        options.push({ value: String(top.id), label: withEmoji(top) });
        for (const child of top.children) {
            options.push({ value: String(child.id), label: `${top.name} › ${withEmoji(child)}` });
        }
    }
    return options;
}

/**
 * Usage counts per category id for the category picker: the API counts each category itself, and a subcategory's uses
 * also rank its parent in the top-level grid.
 */
export function rollUpUsage(rows: { categoryId: number; count: number }[], tree: Category[] | null): Record<number, number> {
    const index = indexCategories(tree);
    const counts: Record<number, number> = {};
    for (const { categoryId, count } of rows) {
        counts[categoryId] = (counts[categoryId] ?? 0) + count;
        const parent = index.get(categoryId)?.parent;
        if (parent) counts[parent.id] = (counts[parent.id] ?? 0) + count;
    }
    return counts;
}

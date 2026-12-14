import { useCallback, useMemo, useRef, useState, type ReactNode } from 'react';
import { Modal } from '@mantine/core';
import { useHotkeys, useMediaQuery } from '@mantine/hooks';
import { useTranslation } from 'react-i18next';
import { categoriesApi } from '../../api/categories';
import { useData } from '../../context/data';
import { QuickAddContext, type QuickAddContextValue } from '../../context/quickAdd';
import type { CategoryUsage, Transaction } from '../../types/ledger';
import { indexCategories } from '../../utils/categories';
import { TransactionForm } from './TransactionForm';

/** "Most used" looks at this many days of transactions. */
const USAGE_DAYS = 90;
/** Usage counts older than this are fetched again when the form opens. */
const USAGE_MAX_AGE_MS = 5 * 60 * 1000;

interface FormState {
    opened: boolean;
    transaction?: Transaction;
    /** New for every opening, so the form starts fresh. */
    key: number;
}

/**
 * Owns the quick-add modal (full screen on mobile) and the "most used categories" counts. Press "n" anywhere outside
 * a text field to open it.
 */
export function QuickAddProvider({ children }: { children: ReactNode }) {
    const { t } = useTranslation();
    const { categories, version } = useData();
    const isMobile = useMediaQuery('(max-width: 48em)');
    const [form, setForm] = useState<FormState>({ opened: false, key: 0 });
    const [usageRows, setUsageRows] = useState<CategoryUsage[]>([]);
    const usageLoaded = useRef<{ at: number; version: number } | null>(null);

    const loadUsage = useCallback(() => {
        const loaded = usageLoaded.current;
        const now = Date.now();
        if (loaded && loaded.version === version && now - loaded.at < USAGE_MAX_AGE_MS) return;
        usageLoaded.current = { at: now, version };
        categoriesApi
            .usage(USAGE_DAYS)
            .then(setUsageRows)
            .catch(() => {
                // Not essential: the categories just stay in alphabetical order.
                usageLoaded.current = null;
            });
    }, [version]);

    // The API counts uses per category; a subcategory's uses also rank its parent in the top-level grid. Rolled up
    // here rather than when the rows arrive, so rows fetched before the categories loaded still count for parents.
    const usage = useMemo(() => {
        const index = indexCategories(categories);
        const counts: Record<number, number> = {};
        for (const { categoryId, count } of usageRows) {
            counts[categoryId] = (counts[categoryId] ?? 0) + count;
            const parent = index.get(categoryId)?.parent;
            if (parent) counts[parent.id] = (counts[parent.id] ?? 0) + count;
        }
        return counts;
    }, [usageRows, categories]);

    const open = useCallback(
        (transaction?: Transaction) => {
            if (!transaction) loadUsage();
            setForm(f => ({ opened: true, transaction, key: f.key + 1 }));
        },
        [loadUsage],
    );
    const close = useCallback(() => setForm(f => ({ ...f, opened: false })), []);

    useHotkeys([['n', () => !form.opened && open()]]);

    const value = useMemo<QuickAddContextValue>(() => ({ open }), [open]);

    return (
        <QuickAddContext.Provider value={value}>
            {children}
            <Modal
                opened={form.opened}
                onClose={close}
                fullScreen={isMobile}
                size="lg"
                title={form.transaction ? t('quickAdd.editTitle') : t('quickAdd.title')}
                radius={isMobile ? 0 : 'md'}
                transitionProps={{ transition: isMobile ? 'slide-up' : 'pop', duration: 150 }}
                styles={{
                    title: { fontWeight: 700, fontSize: 'var(--mantine-font-size-lg)' },
                    // Full screen on an iPhone: keep clear of the notch and the home indicator.
                    header: isMobile ? { paddingTop: 'calc(var(--mantine-spacing-md) + env(safe-area-inset-top))' } : undefined,
                    body: isMobile ? { paddingBottom: 'env(safe-area-inset-bottom)' } : undefined,
                }}
            >
                <TransactionForm key={form.key} transaction={form.transaction} usage={usage} onDone={close} />
            </Modal>
        </QuickAddContext.Provider>
    );
}

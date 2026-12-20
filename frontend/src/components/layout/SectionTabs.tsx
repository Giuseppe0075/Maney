import { Tabs } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { useLocation, useNavigate } from 'react-router-dom';
import { PATHS } from './nav';

/** The pages that sit behind a section's tabs instead of having a navbar entry of their own. */
const SECTIONS = {
    transactions: [
        { path: PATHS.transactions, label: 'nav.list' },
        { path: PATHS.recurring, label: 'nav.recurring' },
    ],
    investments: [
        { path: PATHS.investments, label: 'nav.overview' },
        { path: PATHS.allocation, label: 'nav.allocation' },
    ],
    liquidity: [
        { path: PATHS.liquidity, label: 'nav.overview' },
        { path: PATHS.budgets, label: 'nav.budgets' },
    ],
} as const;

/** Tabs under a section's title (Movimenti, Investimenti, Liquidità) that switch between its pages. */
export function SectionTabs({ section }: { section: keyof typeof SECTIONS }) {
    const { t } = useTranslation();
    const { pathname } = useLocation();
    const navigate = useNavigate();
    return (
        <Tabs value={pathname} onChange={path => path && navigate(path)} mb="md">
            <Tabs.List>
                {SECTIONS[section].map(({ path, label }) => (
                    <Tabs.Tab key={path} value={path}>
                        {t(label)}
                    </Tabs.Tab>
                ))}
            </Tabs.List>
        </Tabs>
    );
}

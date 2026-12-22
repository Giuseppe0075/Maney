import { lazy, type ComponentType } from 'react';
import { QueryClientProvider } from '@tanstack/react-query';
import { MotionConfig } from 'motion/react';
import { createBrowserRouter, Navigate, RouterProvider, useLocation, useParams } from 'react-router-dom';
import { queryClient } from '../data/client';
import { ConfirmHost } from '../ui/ConfirmHost';
import { Toaster } from '../ui/Toaster';
import { LoginPage, RegisterPage } from '../pages/AuthPages';
import { monthOf, today } from '../utils/format';
import { openLastAddress } from '../utils/lastView';
import { PATHS } from './paths';
import { PwaUpdater } from './PwaUpdater';
import { Shell } from './Shell';

// Pages behind the login are loaded on demand.
const named = <K extends string>(load: () => Promise<Record<K, ComponentType>>, name: K) =>
    lazy(() => load().then(module => ({ default: module[name] })));

const WorthPage = named(() => import('../pages/WorthPage'), 'WorthPage');
const FlowsPage = named(() => import('../pages/FlowsPage'), 'FlowsPage');
const InvestPage = named(() => import('../pages/InvestPage'), 'InvestPage');
const InstrumentPage = named(() => import('../pages/InstrumentPage'), 'InstrumentPage');
const AccountsPage = named(() => import('../pages/manage/AccountsPage'), 'AccountsPage');
const RecurringPage = named(() => import('../pages/manage/RecurringPage'), 'RecurringPage');
const BudgetsPage = named(() => import('../pages/manage/BudgetsPage'), 'BudgetsPage');
const CategoriesPage = named(() => import('../pages/manage/CategoriesPage'), 'CategoriesPage');
const InstrumentsPage = named(() => import('../pages/manage/InstrumentsPage'), 'InstrumentsPage');
const AssetsPage = named(() => import('../pages/manage/AssetsPage'), 'AssetsPage');
const ImportPage = named(() => import('../pages/manage/ImportPage'), 'ImportPage');
const ReviewPage = named(() => import('../pages/manage/ReviewPage'), 'ReviewPage');
const HistoryImportPage = named(() => import('../pages/manage/HistoryImportPage'), 'HistoryImportPage');
const SettingsPage = named(() => import('../pages/manage/SettingsPage'), 'SettingsPage');
const NotFoundPage = named(() => import('../pages/NotFoundPage'), 'NotFoundPage');

/** Addresses from before this design (bookmarks, and the phone's share sheet that lands on /bank-import). */
function Moved({ to }: { to: string }) {
    const { search } = useLocation();
    const { id } = useParams();
    return <Navigate to={`${to.replace(':id', id ?? '')}${search}`} replace />;
}

const MOVED: Record<string, string> = {
    '/bank-import': PATHS.import,
    '/bank-import/:id': `${PATHS.import}/:id`,
    '/liquidity': PATHS.flows,
    '/liquidity/budgets': PATHS.budgets,
    '/transactions/recurring': PATHS.recurring,
    '/investments/allocation': PATHS.invest,
    '/categories/:tab': PATHS.categories,
    '/other-assets/:id': PATHS.assets,
    '/assets': PATHS.assets,
    '/transactions': PATHS.flows,
    '/reports': PATHS.flows,
    '/budgets': PATHS.budgets,
    '/recurring': PATHS.recurring,
    '/allocation': PATHS.invest,
    '/instruments': PATHS.instruments,
    '/categories': PATHS.categories,
    '/import': PATHS.history,
    '/more': PATHS.settings,
    '/homepage': PATHS.worth,
    '/user/portfolio': PATHS.assets,
    '/user/illiquid-asset/:id': PATHS.assets,
    '/user/accounts': PATHS.accounts,
    '/user/import': PATHS.history,
    '/user/investments': PATHS.invest,
    '/user/instruments': PATHS.instruments,
    '/user/dashboard': PATHS.worth,
    '/user/reports': PATHS.flows,
};

openLastAddress(monthOf(today()));

const router = createBrowserRouter([
    { path: '/login', element: <LoginPage /> },
    { path: '/register', element: <RegisterPage /> },
    {
        element: <Shell />,
        children: [
            { index: true, element: <WorthPage /> },
            { path: PATHS.flows, element: <FlowsPage /> },
            { path: PATHS.invest, element: <InvestPage /> },
            { path: `${PATHS.invest}/:id`, element: <InstrumentPage /> },
            { path: PATHS.accounts, element: <AccountsPage /> },
            { path: PATHS.recurring, element: <RecurringPage /> },
            { path: PATHS.budgets, element: <BudgetsPage /> },
            { path: PATHS.categories, element: <CategoriesPage /> },
            { path: PATHS.instruments, element: <InstrumentsPage /> },
            { path: PATHS.assets, element: <AssetsPage /> },
            { path: PATHS.import, element: <ImportPage /> },
            { path: `${PATHS.import}/:id`, element: <ReviewPage /> },
            { path: PATHS.history, element: <HistoryImportPage /> },
            { path: PATHS.settings, element: <SettingsPage /> },
            ...Object.entries(MOVED).map(([path, to]) => ({ path, element: <Moved to={to} /> })),
            { path: '*', element: <NotFoundPage /> },
        ],
    },
]);

export function App() {
    return (
        <QueryClientProvider client={queryClient}>
            <MotionConfig reducedMotion="user">
                <RouterProvider router={router} />
                <ConfirmHost />
                <Toaster />
                <PwaUpdater />
            </MotionConfig>
        </QueryClientProvider>
    );
}

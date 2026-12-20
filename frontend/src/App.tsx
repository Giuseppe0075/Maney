import { lazy, useMemo, type ComponentType, type ReactNode } from 'react';
import { BrowserRouter, Navigate, Route, Routes, useLocation, useParams } from 'react-router-dom';
import { MantineProvider, MantineThemeProvider, Modal, createTheme } from '@mantine/core';
import { DatesProvider } from '@mantine/dates';
import { ModalsProvider } from '@mantine/modals';
import { Notifications } from '@mantine/notifications';
import { useTranslation } from 'react-i18next';
import { dayjsLocale } from './i18n';
import { colorSchemeManager, cssVariablesResolver, theme } from './theme';
import { AppLayout } from './components/layout/AppLayout';
import { PwaUpdater } from './components/layout/PwaUpdater';
import { PATHS } from './components/layout/nav';
import { LoginPage } from './pages/LoginPage';
import { RegisterPage } from './pages/RegisterPage';
import { HomePage } from './pages/HomePage';

// Pages behind the login are loaded on demand: the first screen (login or quick-add) stays small.
const named = <K extends string>(load: () => Promise<Record<K, ComponentType>>, name: K) =>
    lazy(() => load().then(module => ({ default: module[name] })));

const DashboardPage = named(() => import('./pages/DashboardPage'), 'DashboardPage');
const InvestmentsPage = named(() => import('./pages/InvestmentsPage'), 'InvestmentsPage');
const TransactionsPage = named(() => import('./pages/TransactionsPage'), 'TransactionsPage');
const LiquidityPage = named(() => import('./pages/LiquidityPage'), 'LiquidityPage');
const MorePage = named(() => import('./pages/MorePage'), 'MorePage');
const ImportPage = named(() => import('./pages/ImportPage'), 'ImportPage');
const BankImportPage = named(() => import('./pages/BankImportPage'), 'BankImportPage');
const BankImportReviewPage = named(() => import('./pages/BankImportReviewPage'), 'BankImportReviewPage');
const InstrumentsPage = named(() => import('./pages/InstrumentsPage'), 'InstrumentsPage');
const CategoriesPage = named(() => import('./pages/CategoriesPage'), 'CategoriesPage');
const PortfolioPage = named(() => import('./pages/PortfolioPage'), 'PortfolioPage');
const IlliquidAssetPage = named(() => import('./pages/IlliquidAssetPage'), 'IlliquidAssetPage');
const SettingsPage = named(() => import('./pages/SettingsPage'), 'SettingsPage');
const RecurringPage = named(() => import('./pages/RecurringPage'), 'RecurringPage');
const BudgetsPage = named(() => import('./pages/BudgetsPage'), 'BudgetsPage');
const AllocationPage = named(() => import('./pages/AllocationPage'), 'AllocationPage');
const NotFoundPage = named(() => import('./pages/NotFoundPage'), 'NotFoundPage');

/** Old bookmark: /user/illiquid-asset/:id. */
/** Redirects to the Liquidity page, keeping the query (the bank import links to ?balance=…). */
function ToLiquidity() {
    const { search } = useLocation();
    return <Navigate to={`${PATHS.liquidity}${search}`} replace />;
}

function LegacyAssetRedirect() {
    const { id } = useParams();
    return <Navigate to={`${PATHS.assets}/${id ?? ''}`} replace />;
}

/** Mantine's date pickers and built-in labels follow the UI language; weeks start on Monday in both. */
function LocalizedProviders({ children }: { children: ReactNode }) {
    const { t, i18n } = useTranslation();
    const close = t('common.close');
    // Merged into the app theme: every modal's close button gets a translated accessible name.
    const localizedTheme = useMemo(
        () =>
            createTheme({
                components: { Modal: Modal.extend({ defaultProps: { closeButtonProps: { 'aria-label': close } } }) },
            }),
        [close],
    );
    return (
        <MantineThemeProvider theme={localizedTheme}>
            <DatesProvider settings={{ locale: dayjsLocale(i18n.resolvedLanguage ?? 'it'), firstDayOfWeek: 1 }}>
                <ModalsProvider labels={{ confirm: t('common.confirm'), cancel: t('common.cancel') }}>
                    {children}
                </ModalsProvider>
            </DatesProvider>
        </MantineThemeProvider>
    );
}

export default function App() {
    return (
        <MantineProvider
            theme={theme}
            colorSchemeManager={colorSchemeManager}
            defaultColorScheme="auto"
            cssVariablesResolver={cssVariablesResolver}
        >
            <LocalizedProviders>
                <Notifications position="top-center" zIndex={1000} />
                <PwaUpdater />
                <BrowserRouter>
                    <Routes>
                        <Route path="/login" element={<LoginPage />} />
                        <Route path="/register" element={<RegisterPage />} />
                        <Route path="/homepage" element={<HomePage />} />

                        <Route element={<AppLayout />}>
                            <Route index element={<DashboardPage />} />
                            <Route path={PATHS.transactions} element={<TransactionsPage />} />
                            <Route path={PATHS.investments} element={<InvestmentsPage />} />
                            <Route path={PATHS.liquidity} element={<LiquidityPage />} />
                            {/* Accounts and Reports became the Liquidity page; old links (and ?balance=…) still work. */}
                            <Route path="/accounts" element={<ToLiquidity />} />
                            <Route path="/reports" element={<ToLiquidity />} />
                            <Route path="/budgets" element={<Navigate to={PATHS.budgets} replace />} />
                            <Route path="/recurring" element={<Navigate to={PATHS.recurring} replace />} />
                            <Route path="/allocation" element={<Navigate to={PATHS.allocation} replace />} />
                            <Route path={PATHS.more} element={<MorePage />} />
                            <Route path={PATHS.import} element={<ImportPage />} />
                            <Route path={PATHS.bankImport} element={<BankImportPage />} />
                            <Route path={`${PATHS.bankImport}/:id`} element={<BankImportReviewPage />} />
                            <Route path={PATHS.instruments} element={<InstrumentsPage />} />
                            <Route path={PATHS.categories} element={<CategoriesPage />} />
                            <Route path={`${PATHS.categories}/:tab`} element={<CategoriesPage />} />
                            <Route path={PATHS.assets} element={<PortfolioPage />} />
                            <Route path={`${PATHS.assets}/:id`} element={<IlliquidAssetPage />} />
                            <Route path={PATHS.settings} element={<SettingsPage />} />
                            <Route path={PATHS.recurring} element={<RecurringPage />} />
                            <Route path={PATHS.budgets} element={<BudgetsPage />} />
                            <Route path={PATHS.allocation} element={<AllocationPage />} />

                            {/* Addresses from before Phase 2. */}
                            <Route path="/user/portfolio" element={<Navigate to={PATHS.assets} replace />} />
                            <Route path="/user/illiquid-asset/:id" element={<LegacyAssetRedirect />} />
                            <Route path="/user/accounts" element={<ToLiquidity />} />
                            <Route path="/user/import" element={<Navigate to={PATHS.import} replace />} />
                            <Route path="/user/investments" element={<Navigate to={PATHS.investments} replace />} />
                            <Route path="/user/instruments" element={<Navigate to={PATHS.instruments} replace />} />
                            <Route path="/user/dashboard" element={<Navigate to={PATHS.dashboard} replace />} />
                            <Route path="/user/reports" element={<ToLiquidity />} />

                            <Route path="*" element={<NotFoundPage />} />
                        </Route>
                    </Routes>
                </BrowserRouter>
            </LocalizedProviders>
        </MantineProvider>
    );
}

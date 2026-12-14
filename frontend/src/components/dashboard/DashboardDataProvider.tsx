import { useCallback, useEffect, useState, type ReactNode } from 'react';
import { reportsApi } from '../../api/reports';
import { DashboardDataContext } from '../../context/dashboardData';
import { useData } from '../../context/data';
import { useLoad, type Loaded } from '../../hooks/useLoad';
import { usePolledLoad } from '../../hooks/usePolledLoad';
import type { ExposureReport } from '../../types/analysis';
import type { NetWorthHistory } from '../../types/reports';

/** Runs `loader` (again whenever it changes) and reports the result; mounted only while some widget needs it. */
function SharedLoad<T>({ loader, onLoaded }: { loader: () => Promise<T>; onLoaded: (loaded: Loaded<T>) => void }) {
    const { data, error, loading, reload } = useLoad<T>(loader);
    useEffect(() => onLoaded({ data, error, loading, reload }), [data, error, loading, reload, onLoaded]);
    return null;
}

/**
 * The data the widgets share, so two widgets never load the same thing: net worth and performance (polled as on
 * Investments); while a history widget is on the page, the month-end history; while a breakdown widget is, the
 * exposure report (one request for all of them).
 */
export function DashboardDataProvider({
    withHistory,
    withExposure,
    children,
}: {
    withHistory: boolean;
    withExposure: boolean;
    children: ReactNode;
}) {
    const { version } = useData();
    const netWorthLoader = useCallback(() => reportsApi.netWorth(), []);
    const performanceLoader = useCallback(() => reportsApi.performance(), []);
    const netWorth = usePolledLoad(netWorthLoader, version);
    const performance = usePolledLoad(performanceLoader, version);
    const quotesAt = performance.now;
    const historyLoader = useCallback(() => {
        void version; // a quick-add or an import changed the data: the history changes too
        return reportsApi.netWorthHistory();
    }, [version]);
    const exposureLoader = useCallback(() => {
        void version; // trades changed: load again
        void quotesAt; // the polled performance arrived, with fresh quotes
        return reportsApi.exposure();
    }, [version, quotesAt]);
    const [history, setHistory] = useState<Loaded<NetWorthHistory> | null>(null);
    const [exposure, setExposure] = useState<Loaded<ExposureReport> | null>(null);

    const value = {
        version,
        netWorth,
        performance,
        history: withHistory ? history : null,
        exposure: withExposure ? exposure : null,
    };
    return (
        <>
            {withHistory && <SharedLoad loader={historyLoader} onLoaded={setHistory} />}
            {withExposure && <SharedLoad loader={exposureLoader} onLoaded={setExposure} />}
            <DashboardDataContext.Provider value={value}>{children}</DashboardDataContext.Provider>
        </>
    );
}

import { useCallback, useMemo, useState, type ReactNode } from 'react';
import { accountsApi } from '../../api/accounts';
import { categoriesApi } from '../../api/categories';
import { tagsApi } from '../../api/tags';
import { DataContext, type DataContextValue } from '../../context/data';
import { useLoad } from '../../hooks/useLoad';

const loadReferenceData = () => Promise.all([accountsApi.list(), categoriesApi.list(), tagsApi.list()]);

export function DataProvider({ children }: { children: ReactNode }) {
    const { data, error, reload } = useLoad(loadReferenceData);
    const [version, setVersion] = useState(0);

    const changed = useCallback(() => {
        setVersion(v => v + 1);
        reload();
    }, [reload]);

    const value = useMemo<DataContextValue>(
        () => ({
            accounts: data?.[0] ?? null,
            categories: data?.[1] ?? null,
            tags: data?.[2] ?? null,
            error,
            version,
            changed,
            refresh: reload,
        }),
        [data, error, version, changed, reload],
    );
    return <DataContext.Provider value={value}>{children}</DataContext.Provider>;
}

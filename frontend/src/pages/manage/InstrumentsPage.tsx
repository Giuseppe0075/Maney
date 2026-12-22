import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { IconPlus } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { PATHS } from '../../app/paths';
import { useInstruments } from '../../data/queries';
import { useApiError } from '../../data/useApiError';
import { AddInstrument } from '../../features/invest/AddInstrument';
import { Frame } from '../../features/manage/Frame';
import { useFormat } from '../../utils/format';
import { taxRatePercent } from '../../utils/instruments';
import { Button } from '../../ui/Button';
import { Sheet } from '../../ui/Sheet';
import { Empty, LoadError, LoadingRows } from '../../ui/States';

/** The instruments in the list, held or not; each opens its own page, where its settings are. */
export function InstrumentsPage() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const navigate = useNavigate();
    const showError = useApiError();
    const { data, error, refetch } = useInstruments();
    const [adding, setAdding] = useState(false);
    const [now] = useState(() => Date.now());
    const sorted = [...(data ?? [])].sort((a, b) => (a.name || a.isin).localeCompare(b.name || b.isin, fmt.locale));
    return (
        <Frame
            place="instruments"
            note={t('instruments.managedNote')}
            action={
                <Button variant="solid" onClick={() => setAdding(true)}>
                    <IconPlus size={18} />
                    {t('instruments.add')}
                </Button>
            }
        >
            {error && !data ? (
                <LoadError message={showError(error) ?? ''} onRetry={() => void refetch()} />
            ) : !data ? (
                <LoadingRows />
            ) : sorted.length === 0 ? (
                <Empty title={t('instruments.empty')}>{t('instruments.emptyHint')}</Empty>
            ) : (
                <ul>
                    {sorted.map(i => (
                        <li key={i.id} className="border-b border-line last:border-0">
                            <Link to={`${PATHS.invest}/${i.id}`} viewTransition className="-mx-3 flex items-center gap-4 rounded-2xl px-3 py-4 hover:bg-fill">
                                <span className="min-w-0 flex-1">
                                    <span className="line-clamp-2 font-semibold">{i.name || i.isin}</span>
                                    <span className="block truncate text-sm text-ink-2">
                                        {[i.symbol, t(`assetClasses.${i.assetClass}`), i.isin, t('manage.instruments.tax', { rate: fmt.toInput(taxRatePercent(i.taxRate)) })].filter(Boolean).join(' · ')}
                                    </span>
                                </span>
                                <span className="shrink-0 text-right">
                                    <span className="num block font-semibold">{i.pending ? t('instruments.pending') : fmt.price(i.quote?.price, i.quote?.currency ?? i.currency)}</span>
                                    {i.quote && <span className="block text-sm text-ink-2">{fmt.age(i.quote.quotedAt, now)}</span>}
                                </span>
                            </Link>
                        </li>
                    ))}
                </ul>
            )}
            <Sheet open={adding} onClose={() => setAdding(false)} title={t('instruments.add')}>
                {adding && <AddInstrument onAdded={added => navigate(`${PATHS.invest}/${added.id}`)} />}
            </Sheet>
        </Frame>
    );
}

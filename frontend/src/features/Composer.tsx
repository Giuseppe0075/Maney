import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { Draft } from '../app/compose';
import { Segmented } from '../ui/Segmented';
import { Sheet } from '../ui/Sheet';
import { MovementForm, type MovementKind } from './MovementForm';
import { RecurringForm } from './RecurringForm';
import { TradeForm } from './TradeForm';

type Tab = MovementKind | 'TRADE';
const NEW: readonly Tab[] = ['EXPENSE', 'INCOME', 'TRANSFER', 'TRADE'];
const EDIT: readonly Tab[] = ['EXPENSE', 'INCOME', 'TRANSFER'];

/** One place to record anything: money out, money in, between accounts, invested. */
export function Composer({ draft, open, onClose }: { draft: Draft; open: boolean; onClose: () => void }) {
    const { t } = useTranslation();
    const [tab, setTab] = useState<Tab>(() =>
        draft.type === 'trade' ? 'TRADE' : draft.type === 'movement' ? ((draft.edit?.kind as MovementKind | undefined) ?? draft.kind ?? 'EXPENSE') : 'EXPENSE',
    );
    const edit = draft.type === 'recurring' ? draft.edit != null : draft.edit != null;
    const title =
        draft.type === 'recurring'
            ? t(edit ? 'recurring.edit' : 'recurring.add')
            : draft.type === 'trade' && edit
              ? t('composer.editTrade')
              : t(edit ? 'quickAdd.editTitle' : 'composer.title');
    const tabs = edit ? (draft.type === 'movement' && tab !== 'ADJUSTMENT' ? EDIT : []) : NEW;

    return (
        <Sheet open={open} onClose={onClose} title={title}>
            {draft.type === 'recurring' ? (
                <RecurringForm draft={draft} onDone={onClose} />
            ) : (
                <div className="grid gap-6">
                    {tabs.length > 0 && (
                        <Segmented
                            full
                            className="max-sm:narrow"
                            size="sm"
                            label={t('quickAdd.kind')}
                            value={tab}
                            onChange={setTab}
                            options={tabs.map(value => ({ value, label: t(`composer.tabs.${value as Exclude<Tab, 'ADJUSTMENT'>}`) }))}
                        />
                    )}
                    {tab === 'TRADE' ? (
                        <TradeForm draft={draft.type === 'trade' ? draft : { type: 'trade' }} onDone={onClose} />
                    ) : (
                        <MovementForm draft={draft.type === 'movement' ? draft : { type: 'movement' }} kind={tab} onDone={onClose} />
                    )}
                </div>
            )}
        </Sheet>
    );
}

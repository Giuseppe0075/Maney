import { useMemo, useState, type FormEvent } from 'react';
import { IconPlus, IconX } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { allocationApi } from '../../api/allocation';
import { useChanged, useInstruments } from '../../data/queries';
import { useFormError } from '../../data/useApiError';
import { ASSET_CLASS_KEYS, type AllocationLevel, type AllocationTargets } from '../../types/planning';
import { MONEY_DECIMALS, parseDecimal, useFormat } from '../../utils/format';
import { targetsBlocker, validateTargets, type TargetRow, type TargetRowError } from '../../utils/planning';
import { Button, IconButton } from '../../ui/Button';
import { cx } from '../../ui/cx';
import { ComboField, TextField } from '../../ui/Field';
import { Segmented } from '../../ui/Segmented';
import { Note } from '../../ui/States';
import { toast } from '../../ui/toast';

const LEVELS = ['ASSET_CLASS', 'INSTRUMENT'] as const;
const emptyRow = (): TargetRow => ({ key: null, pct: '' });

/** Replaces the whole set of targets, of one level, with a live sum that must reach 100. Saving with no rows clears it. */
export function TargetsEditor({ targets, onDone }: { targets: AllocationTargets; onDone: () => void }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const changed = useChanged();
    const toFormError = useFormError();
    const { data: instruments } = useInstruments();
    const [level, setLevel] = useState<AllocationLevel>(targets.level ?? 'ASSET_CLASS');
    const [rows, setRows] = useState<TargetRow[]>(() =>
        targets.targets.length > 0 ? targets.targets.map(target => ({ key: target.key, pct: fmt.toInput(target.targetPct) })) : [emptyRow()],
    );
    const [liquidity, setLiquidity] = useState(() => fmt.toInput(targets.liquidityTarget));
    const [liquidityError, setLiquidityError] = useState<string>();
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);

    const options = useMemo(() => {
        if (level === 'ASSET_CLASS') return ASSET_CLASS_KEYS.map(key => ({ value: key as string, label: t(`assetClasses.${key}`) }));
        const list = (instruments ?? []).map(i => ({ value: `instrument:${i.id}`, label: i.name }));
        // Targets on instruments no longer in the list stay until replaced.
        for (const target of targets.targets) {
            if (target.instrumentId != null && !list.some(o => o.value === target.key)) list.push({ value: target.key, label: target.name ?? t('allocation.unknownInstrument') });
        }
        return list;
    }, [level, instruments, targets.targets, t]);

    const validation = validateTargets(rows, fmt.locale);
    const blocker = targetsBlocker(validation, rows.length, targets.targets.length > 0);
    const setRow = (index: number, change: Partial<TargetRow>) => setRows(previous => previous.map((row, i) => (i === index ? { ...row, ...change } : row)));
    const textOf = (problem: TargetRowError | null) => (problem ? t(`allocation.editor.errors.${problem}`) : undefined);
    const used = new Set(rows.map(row => row.key));

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        if (busy || blocker || !validation.targets) return;
        const cash = parseDecimal(liquidity, fmt.locale, MONEY_DECIMALS);
        if (cash.error || (cash.value != null && cash.value < 0)) {
            setLiquidityError(cash.error === 'tooManyDecimals' ? t('errors.tooManyDecimals', { count: MONEY_DECIMALS }) : t('allocation.editor.errors.liquidity'));
            return;
        }
        setLiquidityError(undefined);
        setError(null);
        setBusy(true);
        try {
            await allocationApi.replaceTargets({ targets: validation.targets, liquidityTarget: cash.value });
            void changed();
            toast({ message: t(validation.targets.length > 0 ? 'allocation.editor.saved' : 'allocation.editor.cleared') });
            onDone();
        } catch (err) {
            const result = toFormError(err);
            if (result) setError([result.message, ...Object.values(result.fieldErrors)].join(' '));
        } finally {
            setBusy(false);
        }
    };

    return (
        <form onSubmit={submit} noValidate className="grid gap-6">
            <div>
                <Segmented
                    full
                    label={t('allocation.editor.level')}
                    value={level}
                    onChange={next => {
                        setLevel(next);
                        setRows([emptyRow()]);
                    }}
                    options={LEVELS.map(value => ({ value, label: t(`allocation.editor.levels.${value}`) }))}
                />
                <p className="mt-2 text-sm text-ink-2">{t('allocation.editor.levelHint')}</p>
            </div>
            <div className="grid gap-2">
                {rows.map((row, index) => {
                    const problem = validation.rowErrors[index];
                    const onKey = problem === 'key' || problem === 'duplicate';
                    return (
                        <div key={index} className="grid grid-cols-[1fr_6.5rem_2.5rem] items-start gap-2">
                            <ComboField
                                quiet
                                label={`${t('allocation.editor.key')} ${index + 1}`}
                                placeholder={t('allocation.editor.key')}
                                options={options.filter(o => o.value === row.key || !used.has(o.value))}
                                value={row.key}
                                onChange={key => setRow(index, { key })}
                                error={onKey ? textOf(problem) : undefined}
                            />
                            <TextField
                                quiet
                                label={`${t('allocation.editor.pct')} ${index + 1}`}
                                placeholder="0"
                                inputMode="decimal"
                                autoComplete="off"
                                suffix="%"
                                value={row.pct}
                                onChange={pct => setRow(index, { pct })}
                                error={!onKey && (row.pct.trim() !== '' || row.key != null) ? textOf(problem) : undefined}
                            />
                            <IconButton className="mt-1" label={`${t('allocation.editor.removeRow')} ${index + 1}`} onClick={() => setRows(previous => previous.filter((_, i) => i !== index))}>
                                <IconX size={16} />
                            </IconButton>
                        </div>
                    );
                })}
                <div className="flex justify-between">
                    <Button size="sm" variant="ghost" disabled={rows.length >= options.length} onClick={() => setRows(previous => [...previous, emptyRow()])}>
                        <IconPlus size={16} />
                        {t('allocation.editor.addRow')}
                    </Button>
                    {rows.length > 0 && (
                        <Button size="sm" variant="ghost" className="text-down" onClick={() => setRows([])}>
                            {t('allocation.editor.clear')}
                        </Button>
                    )}
                </div>
            </div>
            <p className="num rounded-2xl bg-fill px-4 py-3 text-sm" aria-live="polite">
                <b className={cx('font-semibold', !validation.sumOk && 'text-down')}>{t('allocation.editor.sum', { sum: fmt.pct(validation.sum) })}</b>
                {!validation.sumOk && ` · ${t(validation.missing > 0 ? 'allocation.editor.missing' : 'allocation.editor.excess', { points: fmt.number(Math.abs(validation.missing), 2) })}`}
            </p>
            <TextField label={t('allocation.editor.liquidityTarget')} hint={t('allocation.editor.liquidityHint')} inputMode="decimal" autoComplete="off" suffix="€" value={liquidity} onChange={setLiquidity} error={liquidityError} />
            {error && <Note kind="error">{error}</Note>}
            <div>
                <Button type="submit" variant="solid" size="lg" className="w-full" busy={busy} disabled={blocker != null} aria-describedby={blocker ? 'targets-blocker' : undefined}>
                    {t('common.save')}
                </Button>
                {blocker && (
                    <p id="targets-blocker" className="mt-2 text-center text-sm text-ink-2">
                        {t(`allocation.editor.blocked.${blocker}`)}
                    </p>
                )}
            </div>
        </form>
    );
}

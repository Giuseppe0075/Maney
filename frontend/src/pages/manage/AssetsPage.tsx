import { useState, type FormEvent } from 'react';
import { IconPlus, IconTrash } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { illiquidAssetApi } from '../../api/portfolio';
import { useAssets, useNetWorth } from '../../data/queries';
import { useAction } from '../../data/useAction';
import { useApiError } from '../../data/useApiError';
import { useSubmit } from '../../data/useSubmit';
import { Frame } from '../../features/manage/Frame';
import type { IlliquidAsset } from '../../types/portfolio';
import { MONEY_DECIMALS, parseDecimal, useFormat } from '../../utils/format';
import { Button, IconButton } from '../../ui/Button';
import { confirm } from '../../ui/confirm';
import { TextArea, TextField } from '../../ui/Field';
import { Sheet } from '../../ui/Sheet';
import { Empty, LoadError, LoadingRows, Note } from '../../ui/States';
import { toast } from '../../ui/toast';

export function AssetsPage() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const showError = useApiError();
    const action = useAction();
    const { data, error, refetch } = useAssets();
    const [editing, setEditing] = useState<IlliquidAsset | 'new' | null>(null);
    // The server converts the assets in other currencies.
    const { data: netWorth } = useNetWorth();
    const assets = data?.illiquidAssets ?? [];
    const remove = async (asset: IlliquidAsset) => {
        if (await confirm({ title: t('assets.deleteTitle'), message: t('assets.deleteConfirm', { name: asset.name }), action: t('common.delete'), danger: true })) {
            await action.run(() => illiquidAssetApi.remove(asset.id), t('assets.deleted', { name: asset.name }));
        }
    };
    return (
        <Frame
            place="assets"
            note={t('assets.intro')}
            action={
                <Button variant="solid" onClick={() => setEditing('new')}>
                    <IconPlus size={18} />
                    {t('assets.add')}
                </Button>
            }
        >
            {error && !data ? (
                <LoadError message={showError(error) ?? ''} onRetry={() => void refetch()} />
            ) : !data ? (
                <LoadingRows />
            ) : assets.length === 0 ? (
                <Empty title={t('assets.empty')}>{t('assets.emptyHint')}</Empty>
            ) : (
                <>
                    <ul>
                        {assets.map(asset => (
                            <li key={asset.id} className="flex items-center gap-3 border-b border-line">
                                <button type="button" onClick={() => setEditing(asset)} className="-mx-3 flex min-w-0 flex-1 items-center gap-4 rounded-2xl px-3 py-4 text-left hover:bg-fill">
                                    <span className="min-w-0 flex-1">
                                        <span className="block truncate text-[1.0625rem] font-semibold">{asset.name}</span>
                                        {asset.description && <span className="block truncate text-sm text-ink-2">{asset.description}</span>}
                                    </span>
                                    <span className="num text-[1.0625rem] font-semibold">{fmt.money(asset.estimatedValue, asset.currency)}</span>
                                </button>
                                <IconButton label={`${t('common.delete')}: ${asset.name}`} disabled={action.busy} onClick={() => void remove(asset)}>
                                    <IconTrash size={17} />
                                </IconButton>
                            </li>
                        ))}
                    </ul>
                    <p className="num mt-4 text-right font-semibold">
                        <span className="font-normal text-ink-2">{t('assets.total')}</span> {fmt.money(netWorth?.otherAssets.total)}
                    </p>
                </>
            )}
            <Sheet open={editing !== null} onClose={() => setEditing(null)} title={editing === 'new' || !editing ? t('assets.new') : editing.name}>
                {editing && <AssetForm asset={editing === 'new' ? undefined : editing} onDone={() => setEditing(null)} />}
            </Sheet>
        </Frame>
    );
}

function AssetForm({ asset, onDone }: { asset?: IlliquidAsset; onDone: () => void }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const form = useSubmit();
    const [name, setName] = useState(asset?.name ?? '');
    const [description, setDescription] = useState(asset?.description ?? '');
    const [value, setValue] = useState(() => (asset ? fmt.moneyInput(asset.estimatedValue) : ''));
    const submit = async (event: FormEvent) => {
        event.preventDefault();
        const parsed = parseDecimal(value, fmt.locale, MONEY_DECIMALS);
        const done = await form.submit(
            {
                name: name.trim() ? undefined : t('ui.required'),
                estimatedValue: parsed.error || parsed.value == null || parsed.value < 0 ? t('assets.invalidValue') : undefined,
            },
            ['name', 'description', 'estimatedValue'],
            () => {
                const body = { name: name.trim(), description: description.trim(), estimatedValue: parsed.value ?? 0 };
                return asset ? illiquidAssetApi.update(asset.id, body) : illiquidAssetApi.create(body);
            },
        );
        if (!done) return;
        toast({ message: t('assets.saved', { name: name.trim() }) });
        onDone();
    };
    return (
        <form onSubmit={submit} noValidate className="grid gap-5">
            <TextField label={t('assets.name')} value={name} maxLength={255} autoComplete="off" autoFocus={!asset} error={form.fields.name} onChange={next => (setName(next), form.clear('name'))} />
            <TextField label={t('assets.value')} value={value} inputMode="decimal" autoComplete="off" suffix="€" error={form.fields.estimatedValue} onChange={next => (setValue(next), form.clear('estimatedValue'))} />
            <TextArea label={t('assets.description')} value={description} maxLength={255} rows={3} error={form.fields.description} onChange={setDescription} />
            {form.error && <Note kind="error">{form.error}</Note>}
            <Button type="submit" variant="solid" size="lg" busy={form.busy}>
                {t('common.save')}
            </Button>
        </form>
    );
}

import { useCallback, useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { Alert, Button, Card, Group, Stack, Text, TextInput, Textarea, Title } from '@mantine/core';
import { modals } from '@mantine/modals';
import { notifications } from '@mantine/notifications';
import { IconArrowLeft, IconPencil, IconTrash } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { ApiError } from '../api/client';
import { illiquidAssetApi } from '../api/portfolio';
import { PATHS } from '../components/layout/nav';
import { ErrorAlert, LoadingState } from '../components/states';
import { useFormError } from '../hooks/useApiError';
import { useLoad } from '../hooks/useLoad';
import type { IlliquidAsset, IlliquidAssetInput } from '../types/portfolio';
import { MONEY_DECIMALS, parseDecimal, useFormat } from '../utils/format';
import { CountUp } from '../components/CountUp';

/**
 * View, create and edit one "other asset". `/other-assets/new` starts with an empty form; an existing asset opens read-only
 * with Edit and Delete.
 */
export function IlliquidAssetPage() {
    const { t } = useTranslation();
    const { id } = useParams<{ id: string }>();
    const isNew = id === 'new';
    const loader = useCallback(
        () => (isNew || !id ? Promise.resolve(null) : illiquidAssetApi.get(id)),
        [id, isNew],
    );
    const { data: asset, error, loading, reload } = useLoad<IlliquidAsset | null>(loader);
    const [editing, setEditing] = useState(false);

    const back = (
        <Button component={Link} to={PATHS.assets} variant="subtle" leftSection={<IconArrowLeft size={16} />} mb="sm" px={0}>
            {t('assets.back')}
        </Button>
    );

    if (loading) return <>{back}<LoadingState /></>;
    if (error) return <>{back}<ErrorAlert message={error} onRetry={reload} /></>;

    return (
        <>
            {back}
            <Title order={1} size="h2" mb="md">
                {isNew ? t('assets.new') : asset?.name}
            </Title>
            <Card withBorder maw={560}>
                {isNew || editing ? (
                    <AssetForm
                        asset={asset ?? undefined}
                        onSaved={() => {
                            setEditing(false);
                            reload();
                        }}
                        onCancel={isNew ? undefined : () => setEditing(false)}
                    />
                ) : (
                    asset && <AssetView asset={asset} onEdit={() => setEditing(true)} />
                )}
            </Card>
        </>
    );
}

function AssetView({ asset, onEdit }: { asset: IlliquidAsset; onEdit: () => void }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const navigate = useNavigate();
    const toFormError = useFormError();
    const [error, setError] = useState<string | null>(null);

    const confirmDelete = () =>
        modals.openConfirmModal({
            title: t('assets.deleteTitle'),
            children: <Text size="sm">{t('assets.deleteConfirm', { name: asset.name })}</Text>,
            labels: { confirm: t('common.delete'), cancel: t('common.cancel') },
            confirmProps: { color: 'red' },
            onConfirm: async () => {
                try {
                    await illiquidAssetApi.remove(asset.id);
                    notifications.show({ message: t('assets.deleted', { name: asset.name }), color: 'gray' });
                    navigate(PATHS.assets);
                } catch (err) {
                    if (err instanceof ApiError && err.status === 404) setError(t('assets.notFound'));
                    else {
                        const result = toFormError(err);
                        if (result) setError(result.message);
                    }
                }
            },
        });

    return (
        <Stack gap="sm">
            <div>
                <Text size="sm" c="dimmed">
                    {t('assets.value')}
                </Text>
                <Text fz={28} fw={700}>
                    <CountUp value={asset.estimatedValue} format={value => fmt.money(value, asset.currency)} />
                </Text>
            </div>
            <div>
                <Text size="sm" c="dimmed">
                    {t('assets.description')}
                </Text>
                <Text style={{ whiteSpace: 'pre-line' }}>{asset.description || '—'}</Text>
            </div>
            {error && <ErrorAlert message={error} />}
            <Group mt="sm">
                <Button leftSection={<IconPencil size={16} />} onClick={onEdit}>
                    {t('common.edit')}
                </Button>
                <Button variant="light" color="red" leftSection={<IconTrash size={16} />} onClick={confirmDelete}>
                    {t('common.delete')}
                </Button>
            </Group>
        </Stack>
    );
}

function AssetForm({ asset, onSaved, onCancel }: { asset?: IlliquidAsset; onSaved: () => void; onCancel?: () => void }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const navigate = useNavigate();
    const toFormError = useFormError();
    const [name, setName] = useState(asset?.name ?? '');
    const [description, setDescription] = useState(asset?.description ?? '');
    const [value, setValue] = useState(() => (asset ? fmt.toInput(asset.estimatedValue) : ''));
    const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
    const [formError, setFormError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        setFormError(null);
        const { value: estimatedValue, error } = parseDecimal(value, fmt.locale, MONEY_DECIMALS);
        if (error === 'tooManyDecimals') {
            return setFieldErrors({ estimatedValue: t('errors.tooManyDecimals', { count: MONEY_DECIMALS }) });
        }
        if (estimatedValue == null || estimatedValue < 0) return setFieldErrors({ estimatedValue: t('assets.invalidValue') });
        setFieldErrors({});
        const body: IlliquidAssetInput = { name: name.trim(), description: description.trim(), estimatedValue };
        setBusy(true);
        try {
            if (asset) {
                await illiquidAssetApi.update(asset.id, body);
                notifications.show({ message: t('assets.saved', { name: body.name }), color: 'teal' });
                onSaved();
            } else {
                const created = await illiquidAssetApi.create(body);
                notifications.show({ message: t('assets.saved', { name: body.name }), color: 'teal' });
                navigate(`${PATHS.assets}/${created.id}`, { replace: true });
            }
        } catch (err) {
            const result = toFormError(err);
            if (result) {
                setFieldErrors(result.fieldErrors);
                setFormError(Object.keys(result.fieldErrors).length > 0 ? null : result.message);
            }
        } finally {
            setBusy(false);
        }
    };

    return (
        <form onSubmit={submit}>
            <Stack gap="sm">
                <TextInput
                    data-autofocus
                    label={t('assets.name')}
                    required
                    maxLength={255}
                    value={name}
                    onChange={e => setName(e.currentTarget.value)}
                    error={fieldErrors.name}
                />
                <Textarea
                    label={t('assets.description')}
                    maxLength={255}
                    autosize
                    minRows={3}
                    value={description}
                    onChange={e => setDescription(e.currentTarget.value)}
                    error={fieldErrors.description}
                />
                <TextInput
                    label={t('assets.value')}
                    inputMode="decimal"
                    required
                    value={value}
                    onChange={e => setValue(e.currentTarget.value)}
                    error={fieldErrors.estimatedValue}
                    rightSection={<Text c="dimmed" size="sm">{asset?.currency ?? 'EUR'}</Text>}
                    rightSectionWidth={52}
                />
                {formError && (
                    <Alert color="red" variant="light">
                        {formError}
                    </Alert>
                )}
                <Group justify="flex-end" mt="sm">
                    {onCancel && (
                        <Button variant="default" onClick={onCancel} disabled={busy}>
                            {t('common.cancel')}
                        </Button>
                    )}
                    <Button type="submit" loading={busy}>
                        {t('common.save')}
                    </Button>
                </Group>
            </Stack>
        </form>
    );
}

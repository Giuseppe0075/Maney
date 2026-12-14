import { useCallback, useMemo, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import {
    ActionIcon,
    Alert,
    Anchor,
    Badge,
    Button,
    Card,
    FileInput,
    Group,
    Menu,
    Select,
    Stack,
    Table,
    Text,
    Title,
} from '@mantine/core';
import { useMediaQuery } from '@mantine/hooks';
import { modals } from '@mantine/modals';
import { notifications } from '@mantine/notifications';
import { IconDotsVertical, IconFileTypeCsv, IconPencil, IconTrash, IconUpload } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { bankImportsApi } from '../api/bankImports';
import { bankMappingsApi } from '../api/bankMappings';
import { ApiError } from '../api/client';
import { MappingEditor } from '../components/bankimport/MappingEditor';
import { IMPORT_STATUS_COLOR, formatName } from '../components/bankimport/labels';
import { NUMERIC_CELL } from '../components/charts/style';
import { PATHS } from '../components/layout/nav';
import { Empty, ErrorAlert, LoadingState, PageHeader } from '../components/states';
import { useData } from '../context/data';
import { useApiError } from '../hooks/useApiError';
import { useLoad } from '../hooks/useLoad';
import { MAX_UPLOAD_BYTES, type BankImportSummary, type BankMapping } from '../types/bankImport';
import { decodeCsv } from '../utils/csvPreview';
import { useFormat } from '../utils/format';

const NEW_MAPPING = 'new';
const REVOLUT = 'preset:REVOLUT';
const LAST_ACCOUNT_KEY = 'maney.bankImport.account';

function savedAccount(): string | null {
    try {
        return localStorage.getItem(LAST_ACCOUNT_KEY);
    } catch {
        return null;
    }
}

/** "Importa da banca": pick the account and the format, upload the CSV, then review it (its own page). */
export function BankImportPage() {
    const { t } = useTranslation();
    return (
        <>
            <PageHeader title={t('bankImport.title')} />
            <Stack gap="lg">
                <Text size="sm" c="dimmed">
                    {t('bankImport.intro')}
                </Text>
                <UploadCard />
                <History />
            </Stack>
        </>
    );
}

interface PickedFile {
    file: File;
    text: string;
}

function UploadCard() {
    const { t } = useTranslation();
    const navigate = useNavigate();
    const { accounts } = useData();
    const onApiError = useApiError();
    const loadMappings = useCallback(() => bankMappingsApi.list(), []);
    const mappings = useLoad(loadMappings);

    const open = useMemo(() => (accounts ?? []).filter(a => !a.archived), [accounts]);
    const [accountChoice, setAccountChoice] = useState<string | null>(savedAccount);
    const accountId = open.some(a => String(a.id) === accountChoice) ? accountChoice : open.length === 1 ? String(open[0].id) : null;
    const [formatChoice, setFormatChoice] = useState<string | null>(null);
    const [picked, setPicked] = useState<PickedFile | null>(null);
    const [fileError, setFileError] = useState<string | null>(null);
    const [uploadError, setUploadError] = useState<string | null>(null);
    const [editing, setEditing] = useState<BankMapping | 'new' | null>(null);
    const [busy, setBusy] = useState(false);

    // The account's own mapping is the default format; Revolut when the account has none.
    const accountMapping = (mappings.data ?? []).find(m => accountId != null && String(m.accountId) === accountId);
    const format = formatChoice ?? (accountMapping ? `mapping:${accountMapping.id}` : REVOLUT);
    const chosenMapping = format.startsWith('mapping:')
        ? (mappings.data ?? []).find(m => `mapping:${m.id}` === format)
        : undefined;
    const showEditor = editing !== null || format === NEW_MAPPING;

    const accountName = (id: number | null) => (accounts ?? []).find(a => a.id === id)?.name;
    const formatOptions = [
        { group: t('bankImport.presetsGroup'), items: [{ value: REVOLUT, label: t('bankImport.presets.REVOLUT') }] },
        ...((mappings.data ?? []).length > 0
            ? [
                  {
                      group: t('bankImport.mappingsGroup'),
                      items: (mappings.data ?? []).map(m => ({
                          value: `mapping:${m.id}`,
                          label: m.accountId && accountName(m.accountId) ? `${m.name} (${accountName(m.accountId)})` : m.name,
                      })),
                  },
              ]
            : []),
        { group: t('bankImport.otherGroup'), items: [{ value: NEW_MAPPING, label: t('bankImport.newMapping') }] },
    ];

    const chooseAccount = (value: string | null) => {
        setAccountChoice(value);
        setFormatChoice(null);
        setEditing(null);
        try {
            if (value) localStorage.setItem(LAST_ACCOUNT_KEY, value);
        } catch {
            // Private mode: not remembered.
        }
    };

    const onFile = async (file: File | null) => {
        setUploadError(null);
        setFileError(null);
        if (!file) return setPicked(null);
        if (file.size > MAX_UPLOAD_BYTES) {
            setPicked(null);
            return setFileError(t('bankImport.tooLarge'));
        }
        if (file.size === 0) {
            setPicked(null);
            return setFileError(t('bankImport.emptyFile'));
        }
        setPicked({ file, text: decodeCsv(await file.arrayBuffer()) });
    };

    const upload = async (mappingId: number | null) => {
        if (!picked || !accountId) return;
        setBusy(true);
        setUploadError(null);
        try {
            const created = await bankImportsApi.upload(
                {
                    accountId: Number(accountId),
                    mappingId,
                    preset: mappingId == null ? 'REVOLUT' : null,
                    fileName: picked.file.name,
                },
                picked.file,
            );
            navigate(`${PATHS.bankImport}/${created.id}`);
        } catch (err) {
            const message = onApiError(err);
            const columns = err instanceof ApiError && Array.isArray(err.problem.columns) ? err.problem.columns : [];
            if (message) {
                setUploadError(
                    columns.length > 0 ? `${message} ${t('bankImport.upload.missingColumns', { columns: columns.join(', ') })}` : message,
                );
            }
        } finally {
            setBusy(false);
        }
    };

    const confirmDeleteMapping = (mapping: BankMapping) =>
        modals.openConfirmModal({
            title: t('bankImport.mapping.deleteTitle'),
            children: <Text size="sm">{t('bankImport.mapping.deleteConfirm', { name: mapping.name })}</Text>,
            labels: { confirm: t('common.delete'), cancel: t('common.cancel') },
            confirmProps: { color: 'red' },
            onConfirm: async () => {
                try {
                    await bankMappingsApi.delete(mapping.id);
                    setFormatChoice(null);
                    mappings.reload();
                    notifications.show({ message: t('bankImport.mapping.deleted', { name: mapping.name }), color: 'gray' });
                } catch (err) {
                    const message = onApiError(err);
                    if (message) notifications.show({ message, color: 'red' });
                }
            },
        });

    const onSaved = (mapping: BankMapping) => {
        mappings.reload();
        setEditing(null);
        setFormatChoice(`mapping:${mapping.id}`);
        notifications.show({ message: t('bankImport.mapping.saved', { name: mapping.name }), color: 'teal' });
        if (picked) void upload(mapping.id);
    };

    if (accounts && open.length === 0) {
        return (
            <Card withBorder>
                <Empty title={t('bankImport.noAccounts')} description={t('bankImport.noAccountsHint')}>
                    <Button component={Link} to={PATHS.accounts}>
                        {t('nav.accounts')}
                    </Button>
                </Empty>
            </Card>
        );
    }

    return (
        <Card withBorder component="section">
            <Stack gap="sm">
                <Title order={2} size="h4">
                    {t('bankImport.upload.title')}
                </Title>
                <Group grow align="flex-start" wrap="wrap" preventGrowOverflow={false}>
                    <Select
                        label={t('bankImport.upload.account')}
                        placeholder={t('bankImport.upload.accountPlaceholder')}
                        data={open.map(a => ({ value: String(a.id), label: `${a.name} (${a.currency})` }))}
                        value={accountId}
                        onChange={chooseAccount}
                        allowDeselect={false}
                        miw={220}
                    />
                    <Group gap={4} align="flex-end" wrap="nowrap" miw={220}>
                        <Select
                            label={t('bankImport.upload.format')}
                            data={formatOptions}
                            value={format}
                            onChange={value => {
                                setFormatChoice(value);
                                setEditing(null);
                                setUploadError(null);
                            }}
                            allowDeselect={false}
                            style={{ flex: 1 }}
                        />
                        {chosenMapping && (
                            <Menu position="bottom-end" withinPortal>
                                <Menu.Target>
                                    <ActionIcon
                                        variant="default"
                                        size="lg"
                                        mb={1}
                                        aria-label={t('bankImport.mapping.actionsFor', { name: chosenMapping.name })}
                                    >
                                        <IconDotsVertical size={18} />
                                    </ActionIcon>
                                </Menu.Target>
                                <Menu.Dropdown>
                                    <Menu.Item leftSection={<IconPencil size={16} />} onClick={() => setEditing(chosenMapping)}>
                                        {t('bankImport.mapping.edit')}
                                    </Menu.Item>
                                    <Menu.Item
                                        color="red"
                                        leftSection={<IconTrash size={16} />}
                                        onClick={() => confirmDeleteMapping(chosenMapping)}
                                    >
                                        {t('common.delete')}
                                    </Menu.Item>
                                </Menu.Dropdown>
                            </Menu>
                        )}
                    </Group>
                </Group>
                {mappings.error && <ErrorAlert message={mappings.error} onRetry={mappings.reload} />}
                <FileInput
                    label={t('bankImport.upload.file')}
                    description={t('bankImport.upload.fileHint')}
                    placeholder={t('import.choose')}
                    accept=".csv,text/csv,text/plain"
                    onChange={file => void onFile(file)}
                    leftSection={<IconFileTypeCsv size={18} />}
                    error={fileError}
                    clearable
                    disabled={busy}
                />
                {format === REVOLUT && (
                    <Text size="xs" c="dimmed">
                        {t('bankImport.upload.revolutHint')}
                    </Text>
                )}

                {showEditor ? (
                    <MappingEditor
                        // A new mapping starts again from what the newly picked file suggests.
                        key={
                            editing && editing !== 'new'
                                ? `edit:${editing.id}`
                                : `new:${picked?.file.name ?? ''}:${picked?.file.lastModified ?? 0}`
                        }
                        text={picked?.text ?? null}
                        fileName={picked?.file.name ?? null}
                        accountId={accountId ? Number(accountId) : null}
                        accountName={accountName(accountId ? Number(accountId) : null) ?? null}
                        mapping={editing && editing !== 'new' ? editing : undefined}
                        busy={busy}
                        onSaved={onSaved}
                        onCancel={editing ? () => setEditing(null) : undefined}
                    />
                ) : (
                    <Group>
                        <Button
                            leftSection={<IconUpload size={18} />}
                            disabled={!picked || !accountId}
                            loading={busy}
                            onClick={() => void upload(chosenMapping ? chosenMapping.id : null)}
                        >
                            {t('bankImport.upload.submit')}
                        </Button>
                    </Group>
                )}
                {uploadError && (
                    <Alert color="red" variant="light" title={t('bankImport.upload.failed')}>
                        <Stack gap="xs" align="flex-start">
                            <Text size="sm">{uploadError}</Text>
                            {chosenMapping && !showEditor && (
                                <Button size="xs" variant="light" color="red" onClick={() => setEditing(chosenMapping)}>
                                    {t('bankImport.mapping.edit')}
                                </Button>
                            )}
                        </Stack>
                    </Alert>
                )}
            </Stack>
        </Card>
    );
}

function History() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const navigate = useNavigate();
    const { accounts } = useData();
    const isMobile = useMediaQuery('(max-width: 48em)');
    const load = useCallback(() => bankImportsApi.list(), []);
    const { data, error, loading, reload } = useLoad(load);
    const accountName = (id: number) => (accounts ?? []).find(a => a.id === id)?.name ?? `#${id}`;
    const open = (item: BankImportSummary) => navigate(`${PATHS.bankImport}/${item.id}`);

    const status = (item: BankImportSummary) => (
        <Badge color={IMPORT_STATUS_COLOR[item.status]} variant="light" miw="max-content">
            {t(`bankImport.status.${item.status}`)}
        </Badge>
    );
    const counts = (item: BankImportSummary) =>
        item.status === 'DISCARDED'
            ? t('bankImport.history.discardedCounts', { count: item.rowsRead })
            : t('bankImport.history.counts', {
                  total: item.counts.total,
                  accepted: item.counts.accepted,
                  skipped: item.counts.skipped,
                  duplicates: item.counts.duplicates,
                  pending: item.counts.pending,
              });

    return (
        <Card withBorder component="section">
            <Stack gap="sm">
                <Title order={2} size="h4">
                    {t('bankImport.history.title')}
                </Title>
                {error && <ErrorAlert message={error} onRetry={reload} />}
                {loading && !data && <LoadingState />}
                {data && data.length === 0 && <Text c="dimmed" size="sm">{t('bankImport.history.empty')}</Text>}
                {data && data.length > 0 && isMobile && (
                    <Stack gap="xs">
                        {data.map(item => (
                            <Card key={item.id} withBorder padding="sm" component="article">
                                <Group justify="space-between" wrap="nowrap" align="flex-start">
                                    <Stack gap={2} miw={0}>
                                        <Anchor component={Link} to={`${PATHS.bankImport}/${item.id}`} fw={600} truncate>
                                            {item.fileName ?? t('bankImport.history.noName')}
                                        </Anchor>
                                        <Text size="xs" c="dimmed">
                                            {accountName(item.accountId)} · {formatName(t, item.mappingName, item.preset)} ·{' '}
                                            {fmt.dateTime(item.uploadedAt)}
                                        </Text>
                                        <Text size="xs">{counts(item)}</Text>
                                    </Stack>
                                    {status(item)}
                                </Group>
                            </Card>
                        ))}
                    </Stack>
                )}
                {data && data.length > 0 && !isMobile && (
                    <Table.ScrollContainer minWidth={720}>
                        <Table highlightOnHover verticalSpacing="xs">
                            <Table.Thead>
                                <Table.Tr>
                                    <Table.Th>{t('bankImport.history.uploaded')}</Table.Th>
                                    <Table.Th>{t('bankImport.history.file')}</Table.Th>
                                    <Table.Th>{t('bankImport.upload.account')}</Table.Th>
                                    <Table.Th>{t('bankImport.upload.format')}</Table.Th>
                                    <Table.Th>{t('bankImport.history.status')}</Table.Th>
                                    <Table.Th style={NUMERIC_CELL}>{t('bankImport.history.rows')}</Table.Th>
                                    <Table.Th>{t('bankImport.history.outcome')}</Table.Th>
                                </Table.Tr>
                            </Table.Thead>
                            <Table.Tbody>
                                {data.map(item => (
                                    <Table.Tr key={item.id} onClick={() => open(item)} style={{ cursor: 'pointer' }}>
                                        <Table.Td>{fmt.dateTime(item.uploadedAt)}</Table.Td>
                                        <Table.Td>
                                            <Anchor
                                                component={Link}
                                                to={`${PATHS.bankImport}/${item.id}`}
                                                onClick={e => e.stopPropagation()}
                                            >
                                                {item.fileName ?? t('bankImport.history.noName')}
                                            </Anchor>
                                        </Table.Td>
                                        <Table.Td>{accountName(item.accountId)}</Table.Td>
                                        <Table.Td>{formatName(t, item.mappingName, item.preset)}</Table.Td>
                                        <Table.Td>{status(item)}</Table.Td>
                                        <Table.Td style={NUMERIC_CELL}>{item.rowsRead}</Table.Td>
                                        <Table.Td>
                                            <Text size="sm">{counts(item)}</Text>
                                            {item.errorCount > 0 && (
                                                <Text size="xs" c="red">
                                                    {t('bankImport.history.errors', { count: item.errorCount })}
                                                </Text>
                                            )}
                                        </Table.Td>
                                    </Table.Tr>
                                ))}
                            </Table.Tbody>
                        </Table>
                    </Table.ScrollContainer>
                )}
            </Stack>
        </Card>
    );
}

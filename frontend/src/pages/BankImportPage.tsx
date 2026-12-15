import { useCallback, useEffect, useMemo, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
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
import type { TFunction } from 'i18next';
import { bankImportsApi } from '../api/bankImports';
import { bankMappingsApi } from '../api/bankMappings';
import { sharedStatementsApi } from '../api/sharedStatements';
import { ApiError, errorCode } from '../api/client';
import { MappingEditor } from '../components/bankimport/MappingEditor';
import { SharedInbox } from '../components/bankimport/SharedInbox';
import { IMPORT_STATUS_COLOR, formatName } from '../components/bankimport/labels';
import { NUMERIC_CELL } from '../components/charts/style';
import { PATHS } from '../components/layout/nav';
import { Empty, ErrorAlert, LoadingState, PageHeader } from '../components/states';
import { useData } from '../context/data';
import { useApiError } from '../hooks/useApiError';
import { useLoad } from '../hooks/useLoad';
import { BUILT_IN_FORMATS, MAX_UPLOAD_BYTES, type BankImportSummary, type BankMapping, type UploadPreset } from '../types/bankImport';
import type { ErrorCode } from '../types/errors';
import { NEW_MAPPING, defaultFormatValue, mappingValue, parseFormatValue, presetValue } from '../utils/bankFormat';
import { decodeCsv } from '../utils/csvPreview';
import { useFormat } from '../utils/format';
import { accountForFile, forgetSharedFile, parseSharedParam, readSharedFile, rememberAccountForFile, type SharedSource } from '../utils/sharedFile';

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
                <SharedInbox />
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

/** Problems with recognising the statement: their `detail` says more (the format it looks like, the currencies found). */
const STATEMENT_PROBLEMS: readonly ErrorCode[] = [
    'STATEMENT_FORMAT_UNKNOWN',
    'STATEMENT_FORMAT_MISMATCH',
    'STATEMENT_NO_ACCOUNT_SECTION',
];

/** A failed upload: a title (translated) and the text under it. */
interface UploadProblem {
    title: string;
    message: string;
    code: ErrorCode | null;
}

/** Where to get the file in each built-in format, and what is read from it. */
function formatHint(t: TFunction, preset: UploadPreset | null): string | null {
    switch (preset) {
        case 'AUTO':
            return t('bankImport.upload.autoHint');
        case 'REVOLUT':
            return t('bankImport.upload.revolutHint');
        case 'REVOLUT_REPORT':
            return t('bankImport.upload.revolutReportHint');
        case 'TRADE_REPUBLIC':
            return t('bankImport.upload.tradeRepublicHint');
        default:
            return null;
    }
}

/** The shared file, or null when it is gone or expired. Throws when the server can't be asked. */
async function fetchShared(source: SharedSource | null): Promise<File | null> {
    if (source?.kind === 'device') return readSharedFile().catch(() => null);
    if (source?.kind !== 'inbox') return null;
    try {
        return await sharedStatementsApi.file(source.id);
    } catch (err) {
        if (err instanceof ApiError && err.status === 404) return null;
        throw err;
    }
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
    const [uploadError, setUploadError] = useState<UploadProblem | null>(null);
    const [editing, setEditing] = useState<BankMapping | 'new' | null>(null);
    const [busy, setBusy] = useState(false);
    const [searchParams, setSearchParams] = useSearchParams();
    const shared = searchParams.get('shared');
    const [sharedNotice, setSharedNotice] = useState<'received' | 'failed' | { error: string } | null>(null);
    /** The picked file's id in the server's inbox, when it came from there: uploading it empties its place. */
    const [inboxId, setInboxId] = useState<number | null>(null);

    // The account's own mapping is the default format (a saved mapping is never recognised by itself); else Automatic.
    const accountMapping = (mappings.data ?? []).find(m => accountId != null && String(m.accountId) === accountId);
    const format = formatChoice ?? defaultFormatValue(accountMapping?.id);
    const choice = parseFormatValue(format);
    const chosenMapping = choice?.kind === 'mapping' ? (mappings.data ?? []).find(m => m.id === choice.mappingId) : undefined;
    const chosenPreset = choice?.kind === 'preset' ? choice.preset : null;
    const hint = formatHint(t, chosenPreset);
    const showEditor = editing !== null || choice?.kind === 'new';

    const accountName = (id: number | null) => (accounts ?? []).find(a => a.id === id)?.name;
    const formatOptions = [
        {
            group: t('bankImport.presetsGroup'),
            items: BUILT_IN_FORMATS.map(preset => ({ value: presetValue(preset), label: t(`bankImport.presets.${preset}`) })),
        },
        ...((mappings.data ?? []).length > 0
            ? [
                  {
                      group: t('bankImport.mappingsGroup'),
                      items: (mappings.data ?? []).map(m => ({
                          value: mappingValue(m.id),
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

    // A file shared from another app, kept on this device (Android) or waiting on the server (iPhone). Its account is the one such files went to last time, never the last
    // used for any file: that could be another bank's.
    useEffect(() => {
        let cancelled = false;
        const receive = async () => {
            const source = parseSharedParam(shared);
            let file: File | null = null;
            let error: string | null = null;
            try {
                file = await fetchShared(source);
            } catch (err) {
                if (cancelled) return;
                // No message: it is a 401 and the login page is opening. The file stays in the inbox.
                error = onApiError(err);
                if (!error) return;
            }
            const text = file ? decodeCsv(await file.arrayBuffer()) : '';
            if (cancelled) return;
            void forgetSharedFile().catch(() => undefined);
            if (!shared) return;
            setSearchParams({}, { replace: true });
            // A file over the limit gets its own message under the file field.
            setSharedNotice(error ? { error } : !file ? 'failed' : file.size <= MAX_UPLOAD_BYTES ? 'received' : null);
            // A file picked before stays, with its own place in the inbox.
            if (!file) return;
            setInboxId(source?.kind === 'inbox' ? source.id : null);
            setAccountChoice(accountForFile(text));
            setFormatChoice(null);
            setEditing(null);
            await onFile(file);
        };
        void receive();
        return () => {
            cancelled = true;
        };
        // Once per share: the parameter is removed as soon as the file is read.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [shared]);

    /** Uploads with a saved mapping, else with a built-in format (AUTO sent explicitly). */
    const upload = async (target: { mappingId: number } | { preset: UploadPreset }) => {
        if (!picked || !accountId) return;
        setBusy(true);
        setUploadError(null);
        try {
            const created = await bankImportsApi.upload(
                {
                    accountId: Number(accountId),
                    mappingId: 'mappingId' in target ? target.mappingId : null,
                    preset: 'preset' in target ? target.preset : null,
                    fileName: picked.file.name,
                },
                picked.file,
            );
            rememberAccountForFile(picked.text, accountId);
            // It is imported: if this fails, the file only stays in the list until discarded or a week old.
            if (inboxId !== null) await sharedStatementsApi.delete(inboxId).catch(() => undefined);
            navigate(`${PATHS.bankImport}/${created.id}`);
        } catch (err) {
            const message = onApiError(err);
            if (!message) return;
            const code = errorCode(err);
            if (code && STATEMENT_PROBLEMS.includes(code) && err instanceof ApiError) {
                // The translated reason as the title, the server's detail (in English) under it.
                setUploadError({ title: message, message: err.message, code });
                return;
            }
            const columns = err instanceof ApiError && Array.isArray(err.problem.columns) ? err.problem.columns : [];
            setUploadError({
                title: t('bankImport.upload.failed'),
                message:
                    columns.length > 0 ? `${message} ${t('bankImport.upload.missingColumns', { columns: columns.join(', ') })}` : message,
                code,
            });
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
        setFormatChoice(mappingValue(mapping.id));
        notifications.show({ message: t('bankImport.mapping.saved', { name: mapping.name }), color: 'teal' });
        if (picked) void upload({ mappingId: mapping.id });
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
                {sharedNotice && (
                    <Alert color={sharedNotice === 'received' ? 'teal' : 'orange'} variant="light">
                        {typeof sharedNotice === 'object'
                            ? sharedNotice.error
                            : sharedNotice === 'failed'
                            ? t('bankImport.shared.failed')
                            : accountId
                              ? t('bankImport.shared.received')
                              : t('bankImport.shared.chooseAccount')}
                    </Alert>
                )}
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
                    value={picked?.file ?? null}
                    onChange={file => {
                        setSharedNotice(null);
                        setInboxId(null);
                        void onFile(file);
                    }}
                    leftSection={<IconFileTypeCsv size={18} />}
                    error={fileError}
                    clearable
                    disabled={busy}
                />
                {hint && (
                    <Text size="xs" c="dimmed">
                        {hint}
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
                            onClick={() =>
                                void upload(chosenMapping ? { mappingId: chosenMapping.id } : { preset: chosenPreset ?? 'AUTO' })
                            }
                        >
                            {t('bankImport.upload.submit')}
                        </Button>
                    </Group>
                )}
                {uploadError && (
                    <Alert color="red" variant="light" title={uploadError.title}>
                        <Stack gap="xs" align="flex-start">
                            <Text size="sm" style={{ overflowWrap: 'anywhere' }}>
                                {uploadError.message}
                            </Text>
                            {chosenMapping && !showEditor && (
                                <Button size="xs" variant="light" color="red" onClick={() => setEditing(chosenMapping)}>
                                    {t('bankImport.mapping.edit')}
                                </Button>
                            )}
                            {uploadError.code === 'STATEMENT_FORMAT_UNKNOWN' && !showEditor && (
                                <Button
                                    size="xs"
                                    variant="light"
                                    color="red"
                                    onClick={() => {
                                        setFormatChoice(NEW_MAPPING);
                                        setUploadError(null);
                                    }}
                                >
                                    {t('bankImport.upload.mapColumns')}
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

import { useEffect, useEffectEvent, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { IconArrowRight, IconPencil, IconTrash } from '@tabler/icons-react';
import type { TFunction } from 'i18next';
import { useTranslation } from 'react-i18next';
import { bankImportsApi } from '../../api/bankImports';
import { bankMappingsApi } from '../../api/bankMappings';
import { ApiError, errorCode } from '../../api/client';
import { PATHS } from '../../app/paths';
import { useAccounts, useImports, useMappings } from '../../data/queries';
import { useAction } from '../../data/useAction';
import { useApiError } from '../../data/useApiError';
import { readStorage, writeStorage } from '../../features/formTools';
import { DropZone } from '../../features/import/DropZone';
import { IMPORT_STATUS_CLASS, ROW_STATES, formatName } from '../../features/import/labels';
import { MappingEditor } from '../../features/import/MappingEditor';
import { Frame } from '../../features/manage/Frame';
import { BUILT_IN_FORMATS, MAX_UPLOAD_BYTES, type BankImportSummary, type BankMapping, type UploadPreset } from '../../types/bankImport';
import type { ErrorCode } from '../../types/errors';
import { NEW_MAPPING, defaultFormatValue, mappingValue, parseFormatValue, presetValue } from '../../utils/bankFormat';
import { decodeCsv } from '../../utils/csvPreview';
import { useFormat } from '../../utils/format';
import { accountForFile, forgetSharedFile, readSharedFile, rememberAccountForFile } from '../../utils/sharedFile';
import { Button, ButtonLink } from '../../ui/Button';
import { confirm } from '../../ui/confirm';
import { cx } from '../../ui/cx';
import { SelectField } from '../../ui/Field';
import { Menu } from '../../ui/Menu';
import { Section } from '../../ui/Section';
import { Sheet } from '../../ui/Sheet';
import { Empty, LoadError, LoadingRows, Note } from '../../ui/States';
import { toast } from '../../ui/toast';

const LAST_ACCOUNT_KEY = 'maney.bankImport.account';

/** Problems with recognising the statement: their `detail` says more (the format it looks like, the currencies found). */
const STATEMENT_PROBLEMS: readonly ErrorCode[] = ['STATEMENT_FORMAT_UNKNOWN', 'STATEMENT_FORMAT_MISMATCH', 'STATEMENT_NO_ACCOUNT_SECTION'];

interface PickedFile {
    file: File;
    text: string;
}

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

/** The bank's CSV: drop it, say whose it is, then review it on its own page. */
export function ImportPage() {
    const { t } = useTranslation();
    const { data: accounts } = useAccounts();
    const open = accounts?.filter(a => !a.archived) ?? [];
    return (
        <Frame place="import" note={t('bankImport.intro')}>
            {accounts && open.length === 0 ? (
                <Empty
                    title={t('bankImport.noAccounts')}
                    action={
                        <ButtonLink variant="solid" to={PATHS.accounts}>
                            {t('manage.accounts.title')}
                        </ButtonLink>
                    }
                >
                    {t('bankImport.noAccountsHint')}
                </Empty>
            ) : (
                <Upload />
            )}
            <History />
        </Frame>
    );
}

function Upload() {
    const { t } = useTranslation();
    const navigate = useNavigate();
    const showError = useApiError();
    const action = useAction();
    const { data: accounts } = useAccounts();
    const { data: mappings, error: mappingsError, refetch } = useMappings();
    const open = accounts?.filter(a => !a.archived) ?? [];
    const [accountChoice, setAccountChoice] = useState<string | null>(() => readStorage(LAST_ACCOUNT_KEY));
    const accountId = open.some(a => String(a.id) === accountChoice) ? accountChoice : open.length === 1 ? String(open[0].id) : null;
    const [formatChoice, setFormatChoice] = useState<string | null>(null);
    const [picked, setPicked] = useState<PickedFile | null>(null);
    const [fileError, setFileError] = useState<string | null>(null);
    const [problem, setProblem] = useState<UploadProblem | null>(null);
    const [editing, setEditing] = useState<BankMapping | 'new' | null>(null);
    const [busy, setBusy] = useState(false);
    const [params, setParams] = useSearchParams();
    const shared = params.get('shared');
    const [notice, setNotice] = useState<'received' | 'failed' | null>(null);

    // The account's own mapping is the default format (a saved mapping is never recognised by itself); else Automatic.
    const accountMapping = mappings?.find(m => accountId != null && String(m.accountId) === accountId);
    const format = formatChoice ?? defaultFormatValue(accountMapping?.id);
    const choice = parseFormatValue(format);
    const chosenMapping = choice?.kind === 'mapping' ? mappings?.find(m => m.id === choice.mappingId) : undefined;
    const chosenPreset = choice?.kind === 'preset' ? choice.preset : null;
    const nameOf = (id: number | null) => accounts?.find(a => a.id === id)?.name;
    const formats = [
        ...BUILT_IN_FORMATS.map(preset => ({ value: presetValue(preset), label: t(`bankImport.presets.${preset}`) })),
        ...(mappings ?? []).map(m => ({ value: mappingValue(m.id), label: nameOf(m.accountId) ? `${m.name} (${nameOf(m.accountId)})` : m.name })),
        { value: NEW_MAPPING, label: t('bankImport.newMapping') },
    ];

    const onFile = async (file: File) => {
        setProblem(null);
        const refused = file.size > MAX_UPLOAD_BYTES ? t('bankImport.tooLarge') : file.size === 0 ? t('bankImport.emptyFile') : null;
        setFileError(refused);
        setPicked(refused ? null : { file, text: decodeCsv(await file.arrayBuffer()) });
    };

    // A file shared to the app from another one. Its account is the one such files went to last time, never the last
    // used for any file: that could be another bank's.
    const receive = useEffectEvent((file: File | null, text: string) => {
        void forgetSharedFile().catch(() => undefined);
        if (!shared) return;
        setParams({}, { replace: true });
        setNotice(!file ? 'failed' : file.size <= MAX_UPLOAD_BYTES ? 'received' : null);
        if (!file) return;
        setAccountChoice(accountForFile(text));
        setFormatChoice(null);
        void onFile(file);
    });
    useEffect(() => {
        let current = true;
        const read = async () => {
            const file = shared === 'file' ? await readSharedFile().catch(() => null) : null;
            const text = file ? decodeCsv(await file.arrayBuffer()) : '';
            if (current) receive(file, text);
        };
        void read();
        return () => {
            current = false;
        };
    }, [shared]);

    const upload = async (target: { mappingId: number } | { preset: UploadPreset }) => {
        if (!picked || !accountId) return;
        setBusy(true);
        setProblem(null);
        try {
            const created = await bankImportsApi.upload({ accountId: Number(accountId), fileName: picked.file.name, ...target }, picked.file);
            rememberAccountForFile(picked.text, accountId);
            navigate(`${PATHS.import}/${created.id}`, { viewTransition: true });
        } catch (err) {
            const message = showError(err);
            if (!message) return;
            const code = errorCode(err);
            if (code && STATEMENT_PROBLEMS.includes(code) && err instanceof ApiError) {
                // The translated reason as the title, the server's detail (in English) under it.
                setProblem({ title: message, message: err.message, code });
                return;
            }
            const columns = err instanceof ApiError && Array.isArray(err.problem.columns) ? err.problem.columns : [];
            setProblem({
                title: t('bankImport.upload.failed'),
                message: columns.length > 0 ? `${message} ${t('bankImport.upload.missingColumns', { columns: columns.join(', ') })}` : message,
                code,
            });
        } finally {
            setBusy(false);
        }
    };

    const removeMapping = async (mapping: BankMapping) => {
        const sure = await confirm({ title: t('bankImport.mapping.deleteTitle'), message: t('bankImport.mapping.deleteConfirm', { name: mapping.name }), action: t('common.delete'), danger: true });
        if (sure && (await action.run(() => bankMappingsApi.delete(mapping.id), t('bankImport.mapping.deleted', { name: mapping.name })))) setFormatChoice(null);
    };

    const onSaved = (mapping: BankMapping) => {
        void refetch();
        setEditing(null);
        setFormatChoice(mappingValue(mapping.id));
        toast({ message: t('bankImport.mapping.saved', { name: mapping.name }) });
        if (picked) void upload({ mappingId: mapping.id });
    };

    const isNew = choice?.kind === 'new';
    const submit = () => (isNew ? setEditing('new') : void upload(chosenMapping ? { mappingId: chosenMapping.id } : { preset: chosenPreset ?? 'AUTO' }));

    return (
        <section aria-label={t('bankImport.upload.title')} className="mb-14 grid gap-5">
            {notice && <Note kind={notice === 'failed' ? 'warn' : 'info'}>{t(notice === 'failed' ? 'bankImport.shared.failed' : accountId ? 'bankImport.shared.received' : 'bankImport.shared.chooseAccount')}</Note>}
            <DropZone
                fileName={picked?.file.name ?? null}
                hint={t('bankImport.upload.fileHint')}
                error={fileError}
                disabled={busy}
                onFile={file => {
                    setNotice(null);
                    void onFile(file);
                }}
            />
            <div className="grid items-start gap-4 sm:grid-cols-2">
                <SelectField
                    label={t('bankImport.upload.account')}
                    placeholder={t('bankImport.upload.accountPlaceholder')}
                    value={accountId}
                    options={open.map(a => ({ value: String(a.id), label: `${a.name} (${a.currency})` }))}
                    onChange={value => {
                        setAccountChoice(value);
                        setFormatChoice(null);
                        writeStorage(LAST_ACCOUNT_KEY, value);
                    }}
                />
                <div className="flex items-end gap-1">
                    <SelectField
                        className="flex-1"
                        label={t('bankImport.upload.format')}
                        value={format}
                        options={formats}
                        onChange={value => {
                            setFormatChoice(value);
                            setProblem(null);
                        }}
                    />
                    {chosenMapping && (
                        <Menu
                            className="mb-1"
                            label={t('bankImport.mapping.actionsFor', { name: chosenMapping.name })}
                            actions={[
                                { label: t('bankImport.mapping.edit'), icon: <IconPencil size={17} />, onClick: () => setEditing(chosenMapping) },
                                { label: t('common.delete'), icon: <IconTrash size={17} />, danger: true, onClick: () => void removeMapping(chosenMapping) },
                            ]}
                        />
                    )}
                </div>
            </div>
            {chosenPreset && <p className="-mt-1 max-w-prose text-sm text-ink-2">{formatHint(t, chosenPreset)}</p>}
            {mappingsError && <LoadError message={showError(mappingsError) ?? ''} onRetry={() => void refetch()} />}
            {problem && (
                <Note kind="error" title={problem.title}>
                    <p className="wrap-anywhere">{problem.message}</p>
                    {(chosenMapping || problem.code === 'STATEMENT_FORMAT_UNKNOWN') && (
                        <Button
                            size="sm"
                            className="mt-3"
                            onClick={() => {
                                setProblem(null);
                                if (!chosenMapping) setFormatChoice(NEW_MAPPING);
                                setEditing(chosenMapping ?? 'new');
                            }}
                        >
                            {t(chosenMapping ? 'bankImport.mapping.edit' : 'bankImport.upload.mapColumns')}
                        </Button>
                    )}
                </Note>
            )}
            <Button variant="solid" size="lg" className="justify-self-start max-sm:w-full" disabled={!picked || !accountId} busy={busy} onClick={submit}>
                {t(isNew ? 'bankImport.upload.mapColumns' : 'bankImport.upload.submit')}
                <IconArrowRight size={18} />
            </Button>
            <Sheet wide open={editing !== null} onClose={() => setEditing(null)} title={editing && editing !== 'new' ? t('bankImport.mapping.editTitle', { name: editing.name }) : t('bankImport.mapping.newTitle')}>
                {editing && (
                    <MappingEditor
                        text={picked?.text ?? null}
                        fileName={picked?.file.name ?? null}
                        accountId={accountId ? Number(accountId) : null}
                        accountName={nameOf(accountId ? Number(accountId) : null) ?? null}
                        mapping={editing === 'new' ? undefined : editing}
                        onSaved={onSaved}
                    />
                )}
            </Sheet>
        </section>
    );
}

function History() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const showError = useApiError();
    const { data: accounts } = useAccounts();
    const { data, error, refetch } = useImports();
    const counts = (item: BankImportSummary) => (item.status === 'DISCARDED' ? t('bankImport.history.discardedCounts', { count: item.rowsRead }) : t('bankImport.history.counts', { ...item.counts }));
    return (
        <Section title={t('bankImport.history.title')}>
            {error && !data ? (
                <LoadError message={showError(error) ?? ''} onRetry={() => void refetch()} />
            ) : !data ? (
                <LoadingRows rows={3} />
            ) : data.length === 0 ? (
                <p className="text-ink-2">{t('bankImport.history.empty')}</p>
            ) : (
                <ul>
                    {data.map(item => (
                        <li key={item.id} className="border-b border-line last:border-0">
                            <Link to={`${PATHS.import}/${item.id}`} viewTransition className="-mx-3 block rounded-2xl px-3 py-4 transition-colors hover:bg-fill">
                                <span className="flex items-center justify-between gap-3">
                                    <span className="min-w-0 truncate font-semibold">{item.fileName ?? t('bankImport.history.noName')}</span>
                                    <span className={cx('shrink-0 rounded-full px-3 py-1 text-[0.8125rem] font-semibold', IMPORT_STATUS_CLASS[item.status])}>{t(`bankImport.status.${item.status}`)}</span>
                                </span>
                                <span className="mt-0.5 block text-sm text-ink-2">
                                    {[accounts?.find(a => a.id === item.accountId)?.name ?? `#${item.accountId}`, formatName(t, item.mappingName, item.preset), fmt.dateTime(item.uploadedAt)].join(' · ')}
                                </span>
                                {item.status !== 'DISCARDED' && item.counts.total > 0 && (
                                    <span aria-hidden className="mt-3 flex h-1.5 gap-0.5 overflow-hidden rounded-full">
                                        {ROW_STATES.map(({ filter, color }) => item.counts[filter] > 0 && <span key={filter} style={{ flexGrow: item.counts[filter], background: color }} />)}
                                    </span>
                                )}
                                <span className="mt-1.5 block text-sm">
                                    {counts(item)}
                                    {item.errorCount > 0 && <span className="font-semibold text-down"> · {t('bankImport.history.errors', { count: item.errorCount })}</span>}
                                </span>
                            </Link>
                        </li>
                    ))}
                </ul>
            )}
        </Section>
    );
}

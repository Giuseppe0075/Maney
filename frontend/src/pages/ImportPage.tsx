import { useState } from 'react';
import { Link } from 'react-router-dom';
import {
    Accordion,
    Alert,
    Anchor,
    Button,
    Card,
    FileInput,
    Group,
    List,
    MultiSelect,
    Select,
    Stack,
    Table,
    Text,
    Title,
} from '@mantine/core';
import { IconFileTypeCsv } from '@tabler/icons-react';
import { Trans, useTranslation } from 'react-i18next';
import { importApi } from '../api/import';
import { PATHS } from '../components/layout/nav';
import { ErrorAlert, LoadingState, PageHeader } from '../components/states';
import { useData } from '../context/data';
import { useApiError } from '../hooks/useApiError';
import type { ImportReport, RowIssue } from '../types/ledger';
import type { TradeImportReport } from '../types/investments';
import { useFormat } from '../utils/format';
import { defaultSkippedCategories } from '../utils/sheetImport';

function Issues({ errors, warnings }: { errors: RowIssue[]; warnings: RowIssue[] }) {
    const { t } = useTranslation();
    if (errors.length === 0 && warnings.length === 0) return null;
    const section = (value: string, title: string, issues: RowIssue[], color: string) =>
        issues.length > 0 && (
            <Accordion.Item value={value}>
                <Accordion.Control>
                    <Text c={color} fw={600} size="sm">
                        {title} ({issues.length})
                    </Text>
                </Accordion.Control>
                <Accordion.Panel>
                    <List size="sm" spacing={2}>
                        {issues.map((issue, index) => (
                            <List.Item key={index}>{t('import.row', { row: issue.row, message: issue.message })}</List.Item>
                        ))}
                    </List>
                </Accordion.Panel>
            </Accordion.Item>
        );
    return (
        <Accordion variant="contained" multiple defaultValue={errors.length > 0 ? ['errors'] : []}>
            {section('errors', t('import.errors'), errors, 'red')}
            {section('warnings', t('import.warnings'), warnings, 'orange')}
        </Accordion>
    );
}

function CsvInput({ label, disabled, onFile }: { label: string; disabled: boolean; onFile: (file: File | null) => void }) {
    const { t } = useTranslation();
    return (
        <FileInput
            label={label}
            placeholder={t('import.choose')}
            accept=".csv,text/csv"
            disabled={disabled}
            onChange={onFile}
            leftSection={<IconFileTypeCsv size={18} />}
            clearable
        />
    );
}

/**
 * The "Log Entrate/Uscite" tab: first a dry run that shows what would happen, then the real import. Importing the same
 * file again only adds rows that are new.
 */
function MovementsImport() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { changed } = useData();
    const [csv, setCsv] = useState<string | null>(null);
    const [fileName, setFileName] = useState('');
    const [report, setReport] = useState<ImportReport | null>(null);
    const [skip, setSkip] = useState<string[]>([]);
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const onApiError = useApiError();

    /** firstLook: a newly chosen file, whose PAC categories are left out unless the user puts them back. */
    const run = async (text: string, dryRun: boolean, skipCategories: string[], firstLook = false) => {
        setBusy(true);
        setError(null);
        try {
            let result = await importApi.sheet(text, dryRun, skipCategories);
            if (firstLook) {
                const defaults = defaultSkippedCategories(result.categories.map(c => c.label));
                if (defaults.length > 0) {
                    setSkip(defaults);
                    result = await importApi.sheet(text, true, defaults);
                }
            }
            setReport(result);
            if (!dryRun) changed();
        } catch (err) {
            const message = onApiError(err);
            if (message) setError(message);
        } finally {
            setBusy(false);
        }
    };

    const onFile = async (file: File | null) => {
        setReport(null);
        setSkip([]);
        if (!file) {
            setCsv(null);
            return;
        }
        const text = await file.text();
        setFileName(file.name);
        setCsv(text);
        await run(text, true, [], true);
    };

    const onSkip = (labels: string[]) => {
        setSkip(labels);
        if (csv) void run(csv, true, labels);
    };

    return (
        <Card withBorder component="section">
            <Stack gap="sm">
                <Title order={2} size="h4">
                    {t('import.movements.title')}
                </Title>
                <Text size="sm">
                    <Trans i18nKey="import.movements.help" components={{ b: <strong /> }} />
                </Text>
                <CsvInput label={t('import.file')} disabled={busy} onFile={file => void onFile(file)} />
                {busy && <LoadingState label={t('import.processing')} />}
                {error && <ErrorAlert message={error} />}

                {report && (
                    <Stack gap="sm">
                        {report.dryRun && report.categories.length > 0 && (
                            <MultiSelect
                                label={t('import.movements.skipLabel')}
                                description={t('import.movements.skipHelp')}
                                placeholder={skip.length === 0 ? t('import.movements.skipPlaceholder') : undefined}
                                data={report.categories.map(c => ({
                                    value: c.label,
                                    label: t('import.movements.skipOption', { label: c.label, count: c.rows }),
                                }))}
                                value={skip}
                                onChange={onSkip}
                                disabled={busy}
                                searchable
                                clearable
                            />
                        )}
                        <Title order={3} size="h5">
                            {report.dryRun ? t('import.preview', { file: fileName }) : t('import.done')}
                        </Title>
                        <List size="sm" spacing={2}>
                            <List.Item>{t('import.rowsRead', { count: report.rowsRead })}</List.Item>
                            <List.Item>
                                {report.dryRun
                                    ? t('import.movements.toImport', { count: report.transactions })
                                    : t('import.movements.imported', { count: report.transactions })}
                                {report.firstDate &&
                                    ` ${t('import.range', { from: fmt.date(report.firstDate), to: fmt.date(report.lastDate) })}`}
                            </List.Item>
                            <List.Item>{t('import.duplicates', { count: report.duplicates })}</List.Item>
                            {report.skipped > 0 && (
                                <List.Item>{t('import.movements.skipped', { count: report.skipped })}</List.Item>
                            )}
                            {report.newAccounts.length > 0 && (
                                <List.Item>{t('import.movements.newAccounts', { names: report.newAccounts.join(', ') })}</List.Item>
                            )}
                            {report.newCategories.length > 0 && (
                                <List.Item>
                                    {t('import.movements.newCategories', { names: report.newCategories.join(', ') })}
                                </List.Item>
                            )}
                        </List>
                        {report.accountTotals.length > 0 && (
                            <>
                                <Title order={3} size="h5">
                                    {t('import.movements.byAccount')}
                                </Title>
                                <List size="sm" spacing={2}>
                                    {report.accountTotals.map(total => (
                                        <List.Item key={total.account}>
                                            {total.account}: {fmt.signedMoney(total.net)}
                                        </List.Item>
                                    ))}
                                </List>
                            </>
                        )}
                        <Issues errors={report.errors} warnings={report.warnings} />

                        {report.dryRun ? (
                            <Group>
                                <Button
                                    disabled={busy || !csv || report.errors.length > 0 || report.transactions === 0}
                                    onClick={() => csv && void run(csv, false, skip)}
                                >
                                    {t('import.movements.submit', { count: report.transactions })}
                                </Button>
                            </Group>
                        ) : (
                            <Alert color="teal" variant="light">
                                <Trans
                                    i18nKey="import.movements.after"
                                    components={{ link: <Anchor component={Link} to={PATHS.accounts} /> }}
                                />
                            </Alert>
                        )}
                    </Stack>
                )}
            </Stack>
        </Card>
    );
}

/**
 * The "Log Transazioni" tab: trades settle on the chosen cash account. Same flow as the movements: dry run, then the
 * real import.
 */
function TradesImport() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { accounts: allAccounts, changed } = useData();
    const accounts = allAccounts?.filter(a => a.currency === 'EUR' && !a.archived) ?? null;
    const brokers = accounts?.filter(a => a.type === 'BROKER') ?? [];
    const [accountChoice, setAccountChoice] = useState<string | null>(null);
    const accountId = accountChoice ?? (brokers.length === 1 ? String(brokers[0].id) : null);
    const [csv, setCsv] = useState<string | null>(null);
    const [fileName, setFileName] = useState('');
    const [report, setReport] = useState<TradeImportReport | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const onApiError = useApiError();

    const run = async (text: string, account: string, dryRun: boolean) => {
        setBusy(true);
        setError(null);
        try {
            setReport(await importApi.trades(text, Number(account), dryRun));
            if (!dryRun) changed();
        } catch (err) {
            const message = onApiError(err);
            if (message) setError(message);
        } finally {
            setBusy(false);
        }
    };

    const onAccount = async (value: string | null) => {
        setAccountChoice(value);
        setReport(null);
        if (csv && value) await run(csv, value, true);
    };

    const onFile = async (file: File | null) => {
        setReport(null);
        if (!file) {
            setCsv(null);
            return;
        }
        const text = await file.text();
        setFileName(file.name);
        setCsv(text);
        if (accountId) await run(text, accountId, true);
    };

    const accountName = accounts?.find(a => String(a.id) === accountId)?.name ?? '';

    return (
        <Card withBorder component="section">
            <Stack gap="sm">
                <Title order={2} size="h4">
                    {t('import.trades.title')}
                </Title>
                <Text size="sm">
                    <Trans i18nKey="import.trades.help" components={{ b: <strong /> }} />
                </Text>
                <Group grow align="flex-start" wrap="wrap">
                    <Select
                        label={t('import.trades.account')}
                        data={(accounts ?? []).map(a => ({ value: String(a.id), label: a.name }))}
                        value={accountId}
                        disabled={busy || !accounts}
                        onChange={value => void onAccount(value)}
                        miw={200}
                    />
                    <CsvInput label={t('import.file')} disabled={busy} onFile={file => void onFile(file)} />
                </Group>
                {accounts?.length === 0 && (
                    <Text size="sm" c="dimmed">
                        {t('import.trades.noAccounts')}
                    </Text>
                )}
                {csv && !accountId && (
                    <Text size="sm" c="dimmed">
                        {t('import.trades.chooseAccount')}
                    </Text>
                )}
                {busy && <LoadingState label={t('import.processing')} />}
                {error && <ErrorAlert message={error} />}

                {report && (
                    <Stack gap="sm">
                        <Title order={3} size="h5">
                            {report.dryRun ? t('import.trades.preview', { file: fileName, account: accountName }) : t('import.done')}
                        </Title>
                        <List size="sm" spacing={2}>
                            <List.Item>{t('import.rowsRead', { count: report.rowsRead })}</List.Item>
                            <List.Item>
                                {report.dryRun
                                    ? t('import.trades.toImport', { count: report.trades })
                                    : t('import.trades.imported', { count: report.trades })}
                                {report.firstDate &&
                                    ` ${t('import.range', { from: fmt.date(report.firstDate), to: fmt.date(report.lastDate) })}`}
                            </List.Item>
                            <List.Item>{t('import.duplicates', { count: report.duplicates })}</List.Item>
                            {report.newInstruments.length > 0 && (
                                <List.Item>
                                    {t('import.trades.newInstruments', { names: report.newInstruments.join(', ') })}
                                </List.Item>
                            )}
                        </List>
                        {report.positions.length > 0 && (
                            <>
                                <Title order={3} size="h5">
                                    {t('import.trades.positions')}
                                </Title>
                                <Table.ScrollContainer minWidth={360}>
                                    <Table striped verticalSpacing={4}>
                                        <Table.Thead>
                                            <Table.Tr>
                                                <Table.Th>{t('investments.columns.instrument')}</Table.Th>
                                                <Table.Th ta="right">{t('investments.columns.quantity')}</Table.Th>
                                                <Table.Th ta="right">{t('import.trades.invested')}</Table.Th>
                                            </Table.Tr>
                                        </Table.Thead>
                                        <Table.Tbody>
                                            {report.positions.map(p => (
                                                <Table.Tr key={p.instrument}>
                                                    <Table.Td>{p.instrument}</Table.Td>
                                                    <Table.Td ta="right">{fmt.quantity(p.quantity)}</Table.Td>
                                                    <Table.Td ta="right">{fmt.money(p.invested)}</Table.Td>
                                                </Table.Tr>
                                            ))}
                                        </Table.Tbody>
                                    </Table>
                                </Table.ScrollContainer>
                            </>
                        )}
                        <Issues errors={report.errors} warnings={report.warnings} />

                        {report.dryRun ? (
                            <Group>
                                <Button
                                    disabled={busy || !csv || !accountId || report.errors.length > 0 || report.trades === 0}
                                    onClick={() => csv && accountId && void run(csv, accountId, false)}
                                >
                                    {t('import.trades.submit', { count: report.trades })}
                                </Button>
                            </Group>
                        ) : (
                            <Alert color="teal" variant="light">
                                <Trans
                                    i18nKey="import.trades.after"
                                    components={{
                                        investments: <Anchor component={Link} to={PATHS.investments} />,
                                        instruments: <Anchor component={Link} to={PATHS.instruments} />,
                                    }}
                                />
                            </Alert>
                        )}
                    </Stack>
                )}
            </Stack>
        </Card>
    );
}

export function ImportPage() {
    const { t } = useTranslation();
    return (
        <>
            <PageHeader title={t('import.title')} />
            <Stack gap="lg" maw={760}>
                <MovementsImport />
                <TradesImport />
            </Stack>
        </>
    );
}

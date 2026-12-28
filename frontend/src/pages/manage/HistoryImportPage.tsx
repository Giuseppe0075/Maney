import { useState, type ReactNode } from 'react';
import { useSearchParams } from 'react-router-dom';
import { IconAlertTriangle, IconCheck, IconDownload } from '@tabler/icons-react';
import { Trans, useTranslation } from 'react-i18next';
import { importApi } from '../../api/import';
import { PATHS } from '../../app/paths';
import { useAccounts, useChanged, useHistory } from '../../data/queries';
import { useApiError } from '../../data/useApiError';
import { DropZone } from '../../features/import/DropZone';
import { FileIssues } from '../../features/import/ReviewNotes';
import { Frame } from '../../features/manage/Frame';
import type { RowIssue } from '../../types/ledger';
import type { NetWorthImportReport } from '../../types/reports';
import { decodeCsv } from '../../utils/csvPreview';
import { useFormat, type Formatters } from '../../utils/format';
import { importTemplate, movementsCsv } from '../../utils/importTemplate';
import { knownMonths, LIQUIDITY_TOLERANCE } from '../../utils/worth';
import { isZip, readXlsx } from '../../utils/xlsx';
import { convertYearlyWorkbook, type ConvertedWorkbook, type Place, type WorkbookIssue } from '../../utils/yearlyWorkbook';
import { Button, TextLink } from '../../ui/Button';
import { cx } from '../../ui/cx';
import { SelectField } from '../../ui/Field';
import { Segmented } from '../../ui/Segmented';
import { LoadError, LoadingRows, Note } from '../../ui/States';

const KINDS = ['movements', 'trades', 'netWorth'] as const;

const MOVEMENT_COLUMNS = ['date', 'amount', 'from', 'to', 'category', 'subcategory', 'notes', 'tags', 'counted'] as const;
const REQUIRED_COLUMNS = 4;
/** The account choice for trades that move no money. */
const NO_ACCOUNT = 'none';
const URL_LIFE_MS = 60_000;

/** The past, from a spreadsheet: movements, trades, or the month-end net worth to compare with. */
export function HistoryImportPage() {
    const { t } = useTranslation();
    const [params, setParams] = useSearchParams();
    const kind = KINDS.find(k => k === params.get('what')) ?? 'movements';
    return (
        <Frame place="history" note={t('manage.history.intro')}>
            <div className="-mx-4.5 mb-8 overflow-x-auto px-4.5 [scrollbar-width:none]">
                <Segmented label={t('import.title')} value={kind} onChange={what => setParams({ what }, { replace: true })} options={KINDS.map(value => ({ value, label: t(`manage.history.${value}`) }))} />
            </div>
            {kind === 'movements' ? <MovementsImport /> : kind === 'trades' ? <TradesImport /> : <NetWorthImport />}
        </Frame>
    );
}

interface AnyReport {
    dryRun: boolean;
    errors: RowIssue[];
    warnings: RowIssue[];
}

/** The same path for every import: choosing a file runs a dry run, the button runs the real one. */
function useCsvImport<R extends AnyReport, O>(send: (csv: string, dryRun: boolean, options: O) => Promise<R>, options: O) {
    const showError = useApiError();
    const changed = useChanged();
    const [picked, setPicked] = useState<{ name: string; csv: string } | null>(null);
    const [report, setReport] = useState<R | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const run = async (csv: string, dryRun: boolean, chosen: O) => {
        setBusy(true);
        setError(null);
        try {
            setReport(await send(csv, dryRun, chosen));
            if (!dryRun) void changed();
        } catch (err) {
            setError(showError(err));
        } finally {
            setBusy(false);
        }
    };
    return {
        fileName: picked?.name ?? null,
        csv: picked?.csv ?? null,
        report,
        error,
        busy,
        /** `read` turns the file into CSV text, or says why it can't by throwing an Error with a message for the user. */
        onFile: async (file: File, chosen: O = options, read = async (bytes: ArrayBuffer) => decodeCsv(bytes)) => {
            setReport(null);
            let csv: string;
            try {
                csv = await read(await file.arrayBuffer());
            } catch (err) {
                setPicked(null);
                setError(err instanceof Error ? err.message : String(err));
                return;
            }
            setPicked({ name: file.name, csv });
            await run(csv, true, chosen);
        },
        /** Runs the preview again with other options. */
        preview: (chosen: O) => picked && void run(picked.csv, true, chosen),
        confirm: () => picked && void run(picked.csv, false, options),
    };
}

type Job = Pick<ReturnType<typeof useCsvImport<AnyReport, unknown>>, 'fileName' | 'report' | 'error' | 'busy' | 'confirm'> & { onFile: (file: File) => Promise<void> };

/** File, preview, confirm: the frame around what each import has to say. */
function Steps({ job, excel, before, lines, extra, count, submit, after }: { job: Job; excel?: boolean; before: ReactNode; lines: (string | null)[]; extra?: ReactNode; count: number; submit: string; after: ReactNode }) {
    const { t } = useTranslation();
    const { report } = job;
    return (
        <div className="grid max-w-3xl gap-6">
            {before}
            <DropZone fileName={job.fileName} excel={excel} disabled={job.busy} onFile={file => void job.onFile(file)} />
            {job.busy && !report && <LoadingRows rows={2} />}
            {job.error && <LoadError message={job.error} />}
            {report && (
                <div className={cx('grid gap-6 transition-opacity', job.busy && 'opacity-60')}>
                    {report.dryRun ? (
                        <h2 className="title text-2xl">{t('import.preview', { file: job.fileName ?? '' })}</h2>
                    ) : (
                        <h2 className="title flex items-center gap-3 text-2xl">
                            <span className="grid size-10 place-items-center rounded-full bg-in-soft">
                                <IconCheck size={20} />
                            </span>
                            {t('import.done')}
                        </h2>
                    )}
                    <ul className="grid gap-1.5">
                        {lines.filter(Boolean).map(line => (
                            <li key={line}>{line}</li>
                        ))}
                    </ul>
                    <div>
                        <FileIssues errors={report.errors} warnings={report.warnings} />
                    </div>
                    {extra}
                    {report.dryRun ? (
                        <Button variant="solid" size="lg" className="justify-self-start" busy={job.busy} disabled={report.errors.length > 0 || count === 0} onClick={job.confirm}>
                            {submit}
                        </Button>
                    ) : (
                        <Note>{after}</Note>
                    )}
                </div>
            )}
        </div>
    );
}

function download({ fileName, csv }: { fileName: string; csv: string }) {
    const url = URL.createObjectURL(new Blob([csv], { type: 'text/csv;charset=utf-8' }));
    const link = document.createElement('a');
    link.href = url;
    link.download = fileName;
    link.click();
    // Late enough for iOS, which still reads the file while its download prompt is open.
    setTimeout(() => URL.revokeObjectURL(url), URL_LIFE_MS);
}

/** What the workbook has to say, in words, before what the server says of its rows. */
function useWorkbookIssues() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const where = (at: Place) => t('import.workbook.place', { sheet: at.sheet, row: at.row });
    const say = (issue: WorkbookIssue, format: Formatters): RowIssue => {
        const message = () => {
            switch (issue.kind) {
                case 'outside':
                    return t('import.workbook.outside', { name: issue.name, count: issue.count });
                case 'balance':
                    return t('import.workbook.balance', { account: issue.account, year: issue.year, sheet: format.money(issue.sheetCents / 100), maney: format.money(issue.cents / 100) });
                case 'day':
                    return t('import.workbook.day', { place: where(issue.at), date: format.date(issue.date) });
                default:
                    return t(`import.workbook.${issue.kind}`, { place: where(issue.at) });
            }
        };
        return { row: 0, message: message() };
    };
    return <R extends AnyReport>(report: R, workbook: ConvertedWorkbook): R => {
        const said = (error: boolean) => workbook.issues.filter(i => i.error === error).map(i => say(i, fmt));
        // The server counts the rows of the CSV, under its header: the user has the workbook in front of them.
        const placed = (issue: RowIssue): RowIssue => {
            const at = workbook.places[issue.row - 2];
            return at ? { row: 0, message: t('import.workbook.serverIssue', { place: where(at), message: issue.message }) } : issue;
        };
        return { ...report, errors: [...said(true), ...report.errors.map(placed)], warnings: [...said(false), ...report.warnings.map(placed)] };
    };
}

function MovementsImport() {
    const { t, i18n } = useTranslation();
    const fmt = useFormat();
    const [skip, setSkip] = useState<string[]>([]);
    const job = useCsvImport(importApi.sheet, skip);
    const [workbook, setWorkbook] = useState<ConvertedWorkbook | null>(null);
    const withIssues = useWorkbookIssues();
    const report = job.report && workbook ? withIssues(job.report, workbook) : job.report;
    const read = async (bytes: ArrayBuffer) => {
        if (!isZip(bytes)) {
            setWorkbook(null);
            return decodeCsv(bytes);
        }
        const converted = await readXlsx(bytes).then(convertYearlyWorkbook, () => null);
        setWorkbook(converted);
        if (!converted) throw new Error(t('import.workbook.unknown'));
        return movementsCsv(converted.movements, i18n.language);
    };
    const toggle = (label: string) => {
        const next = skip.includes(label) ? skip.filter(s => s !== label) : [...skip, label];
        setSkip(next);
        job.preview(next);
    };
    const range = report?.firstDate ? ` ${t('import.range', { from: fmt.date(report.firstDate), to: fmt.date(report.lastDate) })}` : '';
    return (
        <Steps
            job={{
                ...job,
                report,
                onFile: file => {
                    setSkip([]);
                    return job.onFile(file, [], read);
                },
            }}
            excel
            before={
                <>
                    <p className="max-w-prose text-ink-2">{t('import.movements.help')}</p>
                    <details className="rounded-2xl bg-fill px-5 py-4">
                        <summary className="font-semibold">{t('import.movements.format.title')}</summary>
                        <dl className="mt-3 grid gap-x-6 gap-y-2 text-sm sm:grid-cols-[auto_1fr]">
                            {MOVEMENT_COLUMNS.map((column, i) => (
                                <div key={column} className="contents">
                                    <dt className="font-semibold">
                                        {t(`import.movements.format.${column}.name`)}
                                        {i < REQUIRED_COLUMNS && <span className="block text-xs font-normal text-ink-2">{t('import.movements.format.required')}</span>}
                                    </dt>
                                    <dd className="text-ink-2 max-sm:mb-2">{t(`import.movements.format.${column}.help`)}</dd>
                                </div>
                            ))}
                        </dl>
                        <p className="mt-3 text-sm text-ink-2">{t('import.movements.format.opening')}</p>
                        <p className="mt-3 text-sm text-ink-2">{t('import.movements.format.footer')}</p>
                        <p className="mt-3 text-sm text-ink-2">{t('import.workbook.help')}</p>
                        <Button size="sm" variant="solid" className="mt-4" onClick={() => download(importTemplate(i18n.language))}>
                            <IconDownload size={16} />
                            {t('import.movements.format.template')}
                        </Button>
                    </details>
                </>
            }
            lines={
                report
                    ? [
                          t('import.rowsRead', { count: report.rowsRead }),
                          t(report.dryRun ? 'import.movements.toImport' : 'import.movements.imported', { count: report.transactions }) + range,
                          t('import.duplicates', { count: report.duplicates }),
                          report.skipped > 0 ? t('import.movements.skipped', { count: report.skipped }) : null,
                          workbook && workbook.openings.length > 0 ? t('import.workbook.openings', { list: workbook.openings.map(o => `${o.account} ${fmt.money(o.cents / 100)}`).join(' · ') }) : null,
                          report.newAccounts.length > 0 ? t('import.movements.newAccounts', { names: report.newAccounts.join(', ') }) : null,
                          report.newCategories.length > 0 ? t('import.movements.newCategories', { names: report.newCategories.join(', ') }) : null,
                      ]
                    : []
            }
            extra={
                report && (
                    <>
                        {report.dryRun && workbook && job.csv && (
                            <div className="rounded-2xl bg-fill px-5 py-4">
                                <p className="text-sm text-ink-2">{t('import.workbook.edit')}</p>
                                <Button size="sm" className="mt-3 bg-fill-2" onClick={() => download({ fileName: (job.fileName ?? 'maney').replace(/\.\w+$/, '') + '.csv', csv: job.csv! })}>
                                    <IconDownload size={16} />
                                    {t('import.workbook.download')}
                                </Button>
                            </div>
                        )}
                        {report.dryRun && report.categories.length > 0 && (
                            <fieldset>
                                <legend className="font-semibold">{t('import.movements.skipLabel')}</legend>
                                <p className="mt-1 mb-3 text-sm text-ink-2">{t('import.movements.skipHelp')}</p>
                                <div className="flex flex-wrap gap-1.5">
                                    {report.categories.map(c => {
                                        const on = skip.includes(c.label);
                                        return (
                                            <button key={c.label} type="button" aria-pressed={on} disabled={job.busy} onClick={() => toggle(c.label)} className={cx('min-h-9 rounded-full px-3.5 py-1.5 text-sm font-medium', on ? 'bg-ink text-bg line-through' : 'bg-fill hover:bg-fill-2')}>
                                                {t('import.movements.skipOption', { label: c.label, count: c.rows })}
                                            </button>
                                        );
                                    })}
                                </div>
                            </fieldset>
                        )}
                        {report.accountTotals.length > 0 && (
                            <div>
                                <h3 className="mb-1 font-semibold">{t('import.movements.byAccount')}</h3>
                                <dl>
                                    {report.accountTotals.map(total => (
                                        <div key={total.account} className="flex justify-between gap-4 border-b border-line py-2.5 last:border-0">
                                            <dt>{total.account}</dt>
                                            <dd className="num font-semibold">{fmt.signedMoney(total.net)}</dd>
                                        </div>
                                    ))}
                                </dl>
                            </div>
                        )}
                    </>
                )
            }
            count={report?.transactions ?? 0}
            submit={t('import.movements.submit', { count: report?.transactions ?? 0 })}
            after={<Trans i18nKey="import.movements.after" components={{ page: <TextLink to={PATHS.accounts} /> }} />}
        />
    );
}

/** Trades move no money by default (the purchases are already among the movements), or settle on a chosen cash account. */
function TradesImport() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const { data: accounts } = useAccounts();
    const [account, setAccount] = useState(NO_ACCOUNT);
    const job = useCsvImport((csv, dryRun, chosen: string) => importApi.trades(csv, chosen === NO_ACCOUNT ? null : Number(chosen), dryRun), account);
    const { report } = job;
    const range = report?.firstDate ? ` ${t('import.range', { from: fmt.date(report.firstDate), to: fmt.date(report.lastDate) })}` : '';
    return (
        <Steps
            job={job}
            before={
                <>
                    <p className="max-w-prose text-ink-2">
                        <Trans i18nKey="import.trades.help" components={{ b: <strong className="text-ink" /> }} />
                    </p>
                    <SelectField
                        className="max-w-sm"
                        label={t('import.trades.account')}
                        value={account}
                        disabled={job.busy}
                        options={[{ value: NO_ACCOUNT, label: t('import.trades.noAccount') }, ...(accounts ?? []).filter(a => a.currency === 'EUR' && !a.archived).map(a => ({ value: String(a.id), label: a.name }))]}
                        onChange={value => {
                            setAccount(value);
                            job.preview(value);
                        }}
                    />
                </>
            }
            lines={
                report
                    ? [
                          t('import.rowsRead', { count: report.rowsRead }),
                          t(report.dryRun ? 'import.trades.toImport' : 'import.trades.imported', { count: report.trades }) + range,
                          t('import.duplicates', { count: report.duplicates }),
                          report.newInstruments.length > 0 ? t('import.trades.newInstruments', { names: report.newInstruments.join(', ') }) : null,
                      ]
                    : []
            }
            extra={
                report &&
                report.positions.length > 0 && (
                    <div>
                        <h3 className="mb-1 font-semibold">{t('import.trades.positions')}</h3>
                        <ul>
                            {report.positions.map(p => (
                                <li key={p.instrument} className="flex justify-between gap-4 border-b border-line py-2.5 last:border-0">
                                    <span className="min-w-0">{p.instrument}</span>
                                    <span className="shrink-0 text-right">
                                        <span className="num block font-semibold">{fmt.money(p.invested)}</span>
                                        <span className="num block text-sm text-ink-2">× {fmt.quantity(p.quantity)}</span>
                                    </span>
                                </li>
                            ))}
                        </ul>
                    </div>
                )
            }
            count={report?.trades ?? 0}
            submit={t('import.trades.submit', { count: report?.trades ?? 0 })}
            after={<Trans i18nKey="import.trades.after" components={{ investments: <TextLink to={PATHS.invest} />, instruments: <TextLink to={PATHS.instruments} /> }} />}
        />
    );
}

function NetWorthImport() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const job = useCsvImport((csv, dryRun) => importApi.netWorth(csv, dryRun), null);
    const { report } = job;
    // The sheet can go further back than the accounts: those months have nothing to be compared with.
    const { data: history } = useHistory();
    const comparable = knownMonths(report?.comparison ?? [], history?.accountsFrom ?? null);
    const range = report?.firstMonth ? ` ${t('import.netWorth.range', { from: fmt.month(report.firstMonth), to: fmt.month(report.lastMonth) })}` : '';
    return (
        <Steps
            job={job}
            before={
                <p className="max-w-prose text-ink-2">
                    <Trans i18nKey="import.netWorth.help" components={{ b: <strong className="text-ink" /> }} />
                </p>
            }
            lines={report ? [t('import.netWorth.monthsRead', { count: report.months }), t(report.dryRun ? 'import.netWorth.toStore' : 'import.netWorth.stored', { count: report.references }) + range] : []}
            extra={comparable.length > 0 && <Comparison rows={comparable} />}
            count={report?.references ?? 0}
            submit={t('import.netWorth.submit', { count: report?.references ?? 0 })}
            after={<Trans i18nKey="import.netWorth.after" components={{ page: <TextLink to={PATHS.worth} /> }} />}
        />
    );
}

function Comparison({ rows }: { rows: NetWorthImportReport['comparison'] }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const isOff = (difference: number | null) => difference !== null && Math.abs(difference) > LIQUIDITY_TOLERANCE;
    const off = rows.filter(row => isOff(row.difference)).length;
    return (
        <div>
            <h3 className="mb-2 flex flex-wrap items-center gap-2 font-semibold">
                {t('import.netWorth.comparison')}
                <span className={cx('rounded-full px-2.5 py-0.5 text-[0.8125rem]', off > 0 ? 'bg-warn/20' : 'bg-in-soft')}>{off > 0 ? t('import.netWorth.flaggedCount', { count: off }) : t('import.netWorth.allMatch')}</span>
            </h3>
            {off > 0 && (
                <Note kind="warn" className="mb-3">
                    <Trans i18nKey="import.netWorth.hint" components={{ page: <TextLink to={PATHS.accounts} /> }} />
                </Note>
            )}
            <div className="max-h-105 overflow-y-auto" tabIndex={0} role="region" aria-label={t('import.netWorth.comparison')}>
                <table className="w-full text-sm">
                    <thead className="sticky top-0 bg-bg text-left text-ink-2">
                        <tr>
                            <th className="py-2 font-medium">{t('dashboard.columns.month')}</th>
                            <th className="py-2 text-right font-medium">{t('dashboard.columns.sheet')}</th>
                            <th className="py-2 text-right font-medium">Maney</th>
                            <th className="py-2 text-right font-medium">{t('dashboard.columns.difference')}</th>
                        </tr>
                    </thead>
                    <tbody>
                        {rows.map(row => (
                            <tr key={row.month} className={cx('border-t border-line', isOff(row.difference) && 'bg-warn/12 font-semibold')}>
                                <td className="py-2 pr-2">{fmt.monthShort(row.month)}</td>
                                <td className="num py-2 text-right">{fmt.money(row.sheetLiquidity)}</td>
                                <td className="num py-2 text-right">{row.maneyLiquidity === null ? t('import.netWorth.noRate') : fmt.money(row.maneyLiquidity)}</td>
                                <td className="num py-2 pl-2 text-right">
                                    {isOff(row.difference) && <IconAlertTriangle size={13} className="mr-1 inline text-warn" aria-label={t('dashboard.differenceFlag')} />}
                                    {fmt.signedMoney(row.difference)}
                                </td>
                            </tr>
                        ))}
                    </tbody>
                </table>
            </div>
        </div>
    );
}

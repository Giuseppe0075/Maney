import { useMemo, useState } from 'react';
import { Trans, useTranslation } from 'react-i18next';
import { PATHS } from '../../app/paths';
import type { NetWorthMonth } from '../../types/reports';
import { useFormat } from '../../utils/format';
import { LIQUIDITY_TOLERANCE, sheetRows } from '../../utils/worth';
import { Button, TextLink } from '../../ui/Button';
import { Section } from '../../ui/Section';
import { Note } from '../../ui/States';

/** The imported sheet's month ends next to Maney's. Nothing without an import, or when the sheet stops before Maney starts. */
export function SheetComparison({ months }: { months: readonly NetWorthMonth[] }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const [open, setOpen] = useState(false);
    const rows = useMemo(() => sheetRows(months), [months]);
    if (rows.length === 0) return null;
    const [latest] = rows;
    const accountsOff = rows.some(row => Math.abs(row.liquidity) > LIQUIDITY_TOLERANCE);
    return (
        <Section
            title={t('worth.sheet.title')}
            note={t('worth.sheet.latest', { month: fmt.month(latest.month), sheet: fmt.money(latest.sheet), maney: fmt.money(latest.maney) })}
            action={
                <Button size="sm" aria-expanded={open} onClick={() => setOpen(!open)}>
                    {open ? t('worth.sheet.hide') : t('worth.sheet.show', { count: rows.length })}
                </Button>
            }
        >
            {open && (
                <div className="grid max-w-3xl gap-4">
                    {accountsOff && (
                        <Note>
                            <Trans i18nKey="import.netWorth.hint" components={{ page: <TextLink to={PATHS.accounts} /> }} />
                        </Note>
                    )}
                    <table className="w-full text-sm sm:text-base">
                        <thead className="text-left text-ink-2">
                            <tr>
                                <th className="py-2 font-medium">{t('dashboard.columns.month')}</th>
                                <th className="py-2 text-right font-medium">{t('dashboard.columns.sheet')}</th>
                                <th className="py-2 text-right font-medium">Maney</th>
                                <th className="py-2 text-right font-medium">{t('dashboard.columns.difference')}</th>
                            </tr>
                        </thead>
                        <tbody>
                            {rows.map(row => (
                                <tr key={row.month} className="border-t border-line">
                                    <th scope="row" className="py-2.5 pr-2 text-left font-medium">
                                        {fmt.monthShort(row.month)}
                                    </th>
                                    <td className="num py-2.5 text-right">{fmt.money(row.sheet)}</td>
                                    <td className="num py-2.5 text-right">{fmt.money(row.maney)}</td>
                                    <td className="num py-2.5 pl-2 text-right font-semibold">{fmt.signedMoney(row.difference)}</td>
                                </tr>
                            ))}
                        </tbody>
                    </table>
                </div>
            )}
        </Section>
    );
}

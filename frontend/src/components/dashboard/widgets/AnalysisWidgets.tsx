import { useTranslation } from 'react-i18next';
import { useDashboardData } from '../../../context/dashboardData';
import { Breakdowns, GainBreakdownCard, ValueOverTime } from '../../analysis/PortfolioAnalysis';
import { PATHS } from '../../layout/nav';
import { breakdownDimension, breakdownTitle } from '../catalog';

export function PortfolioValueWidget() {
    const { version, performance } = useDashboardData();
    return <ValueOverTime version={version} quotesAt={performance.now} />;
}

export function GainBreakdownWidget() {
    return <GainBreakdownCard performance={useDashboardData().performance} />;
}

/** One dimension, chosen in the widget's settings; weights are entered on Investments. */
export function BreakdownWidget({ settings }: { settings: Record<string, string> }) {
    const { t } = useTranslation();
    const { exposure } = useDashboardData();
    return (
        <Breakdowns
            exposure={exposure}
            dimension={breakdownDimension(settings)}
            title={breakdownTitle(t, settings)}
            link={{ to: PATHS.investments, label: t('dashboard.widgets.breakdown.link') }}
        />
    );
}

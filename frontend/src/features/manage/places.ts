import {
    IconBuildingBank,
    IconCategory,
    IconChartLine,
    IconFileImport,
    IconHistory,
    IconHome,
    IconRepeat,
    IconSettings,
    IconTarget,
    IconWand,
    type Icon,
} from '@tabler/icons-react';
import { PATHS } from '../../app/paths';

export type Place = 'accounts' | 'assets' | 'recurring' | 'budgets' | 'import' | 'history' | 'categories' | 'rules' | 'instruments' | 'settings';

export const PLACE_ICONS: Record<Place, Icon> = {
    accounts: IconBuildingBank,
    assets: IconHome,
    recurring: IconRepeat,
    budgets: IconTarget,
    import: IconFileImport,
    history: IconHistory,
    categories: IconCategory,
    rules: IconWand,
    instruments: IconChartLine,
    settings: IconSettings,
};

export const GROUPS: readonly { key: 'own' | 'plan' | 'data' | 'order'; places: readonly Place[] }[] = [
    { key: 'own', places: ['accounts', 'instruments', 'assets'] },
    { key: 'plan', places: ['budgets', 'recurring'] },
    { key: 'data', places: ['import', 'history'] },
    { key: 'order', places: ['categories', 'rules', 'settings'] },
];

export const pathOf = (place: Place) => PATHS[place];

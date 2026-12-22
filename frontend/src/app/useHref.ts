import { useLocation } from 'react-router-dom';
import { isPeriod } from '../utils/flows';
import { monthOf, today } from '../utils/format';
import { flowsPath, rememberedFlowsPeriod } from '../utils/lastView';
import { PATHS, type Place } from './paths';

/** The address of a page in the navigation. "Entrate e uscite" opens on the period it was left on. */
export function useHref(): (place: Place) => string {
    const { pathname, search } = useLocation();
    const month = monthOf(today());
    const here = new URLSearchParams(search).get('p');
    const period = pathname !== PATHS.flows ? rememberedFlowsPeriod(month) : isPeriod(here) ? here : month.slice(0, 4);
    return place => (place === 'flows' ? flowsPath(period, month) : PATHS[place]);
}

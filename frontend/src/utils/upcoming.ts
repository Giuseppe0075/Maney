/** What the recurring movements add up to, and when the next ones fall. */
import type { RecurringTemplate, Schedule } from '../types/planning';
import { addDays } from './format';
import { firstOnOrAfter } from './planning';

const WEEKS_PER_MONTH = 365.25 / 7 / 12;

/** How many times a month a schedule falls on average. */
export function timesPerMonth(schedule: Schedule): number {
    switch (schedule.schedule) {
        case 'MONTHLY':
            return 1;
        case 'WEEKLY':
            return WEEKS_PER_MONTH;
        case 'YEARLY':
            return 1 / 12;
        case 'EVERY_N_MONTHS':
            return schedule.intervalMonths ? 1 / schedule.intervalMonths : 0;
    }
}

/** The monthly average of the active EUR templates; transfers stay out, they are neither income nor expense. */
export function monthlyCommitment(templates: readonly RecurringTemplate[]): { income: number; expense: number } {
    const sum = (kind: 'INCOME' | 'EXPENSE') =>
        templates.filter(x => x.active && x.nextDueOn && x.kind === kind && x.currency === 'EUR').reduce((total, x) => total + x.amount * timesPerMonth(x), 0);
    return { income: sum('INCOME'), expense: sum('EXPENSE') };
}

export interface Occurrence {
    template: RecurringTemplate;
    date: string;
}

/** Every date the active templates fall on from `from` to `to`, both included, soonest first. */
export function upcoming(templates: readonly RecurringTemplate[], from: string, to: string): Occurrence[] {
    const found: Occurrence[] = [];
    for (const template of templates) {
        if (!template.active || !template.nextDueOn) continue;
        let date = firstOnOrAfter(template, template.startOn, template.endOn, template.nextDueOn > from ? template.nextDueOn : from);
        while (date && date <= to) {
            found.push({ template, date });
            date = firstOnOrAfter(template, template.startOn, template.endOn, addDays(date, 1));
        }
    }
    return found.sort((a, b) => a.date.localeCompare(b.date));
}

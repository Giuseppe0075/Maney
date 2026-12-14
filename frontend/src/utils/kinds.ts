import type { TransactionKind } from '../types/ledger';

/** The colour of a kind in the kind switches (quick-add form, quick review): red expense, teal income, blue otherwise. */
export const kindColor = (kind: TransactionKind) => (kind === 'EXPENSE' ? 'red' : kind === 'INCOME' ? 'teal' : 'blue');

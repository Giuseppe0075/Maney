import { useEffect, useMemo, useState, type ReactNode } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import {
    Badge,
    Box,
    Button,
    Card,
    Collapse,
    Divider,
    Group,
    Indicator,
    Select,
    SimpleGrid,
    Stack,
    Text,
    TextInput,
    ThemeIcon,
    UnstyledButton,
} from '@mantine/core';
import { DatePickerInput } from '@mantine/dates';
import { useDebouncedValue, useDisclosure } from '@mantine/hooks';
import {
    IconAdjustments,
    IconArrowsExchange,
    IconFilter,
    IconPlus,
    IconScale,
    IconSearch,
    IconTrendingDown,
    IconTrendingUp,
    IconX,
} from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { transactionsApi } from '../api/transactions';
import { PATHS } from '../components/layout/nav';
import { SectionTabs } from '../components/layout/SectionTabs';
import { Empty, ErrorAlert, LoadingState, PageHeader } from '../components/states';
import { useData } from '../context/data';
import { useQuickAdd } from '../context/quickAdd';
import { useApiError } from '../hooks/useApiError';
import {
    TRANSACTION_KINDS,
    isTradeKind,
    visibleNote,
    type Account,
    type Transaction,
    type TransactionFilter,
    type TransactionKind,
} from '../types/ledger';
import { categoryEmoji, categoryOptions, indexCategories, type CategoryInfo } from '../utils/categories';
import { addDays, monthEnd, monthStart, today, useFormat, type Formatters } from '../utils/format';

const PAGE_SIZE = 50;

const PERIODS = ['all', 'thisMonth', 'lastMonth', 'last3Months', 'thisYear', 'custom'] as const;
type Period = (typeof PERIODS)[number];

function periodRange(period: Period, todayIso: string, from: string | null, to: string | null): [string?, string?] {
    switch (period) {
        case 'thisMonth':
            return [monthStart(todayIso), monthEnd(todayIso)];
        case 'lastMonth': {
            const start = monthStart(todayIso, -1);
            return [start, monthEnd(start)];
        }
        case 'last3Months':
            return [addDays(todayIso, -91), todayIso];
        case 'thisYear':
            return [`${todayIso.slice(0, 4)}-01-01`, `${todayIso.slice(0, 4)}-12-31`];
        case 'custom':
            return [from ?? undefined, to ?? undefined];
        default:
            return [];
    }
}

/**
 * The amount as it affects the user's money: negative when it leaves, positive when it arrives, null for a transfer
 * (unless the list is filtered on one of its accounts).
 */
function signedAmount(transaction: Transaction, accountFilter: number | undefined): number | null {
    switch (transaction.kind) {
        case 'EXPENSE':
        case 'BUY':
            return -transaction.amount;
        case 'INCOME':
        case 'SELL':
            return transaction.amount;
        case 'ADJUSTMENT':
            return transaction.toAccountId != null ? transaction.amount : -transaction.amount;
        case 'TRANSFER':
            if (accountFilter === transaction.fromAccountId) return -transaction.amount;
            if (accountFilter === transaction.toAccountId) return transaction.amount;
            return null;
    }
}

const KIND_ICONS: Record<TransactionKind, typeof IconScale> = {
    EXPENSE: IconTrendingDown,
    INCOME: IconTrendingUp,
    TRANSFER: IconArrowsExchange,
    ADJUSTMENT: IconScale,
    BUY: IconTrendingUp,
    SELL: IconTrendingDown,
};

interface Loaded {
    key: string;
    items: Transaction[];
    page: number;
    totalPages: number;
    totalItems: number;
}

export function TransactionsPage() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const quickAdd = useQuickAdd();
    const { accounts, categories, tags, version, error: refsError } = useData();
    const onApiError = useApiError();
    const [params, setParams] = useSearchParams();
    const [todayIso] = useState(today);
    const [filtersOpen, { toggle: toggleFilters }] = useDisclosure(false);
    const [search, setSearch] = useState('');
    const [debouncedSearch] = useDebouncedValue(search.trim(), 350);

    const period = (PERIODS as readonly string[]).includes(params.get('period') ?? '') ? (params.get('period') as Period) : 'all';
    const [from, to] = periodRange(period, todayIso, params.get('from'), params.get('to'));
    const accountId = params.get('accountId') ?? null;
    const categoryId = params.get('categoryId') ?? null;
    const tag = params.get('tag') ?? null;
    const kindParam = params.get('kind');
    const kind = TRANSACTION_KINDS.includes(kindParam as TransactionKind) ? (kindParam as TransactionKind) : null;

    const filter = useMemo<TransactionFilter>(
        () => ({
            from,
            to,
            accountId: accountId ? Number(accountId) : undefined,
            categoryId: categoryId ? Number(categoryId) : undefined,
            tag: tag ?? undefined,
            kind: kind ?? undefined,
            q: debouncedSearch || undefined,
        }),
        [from, to, accountId, categoryId, tag, kind, debouncedSearch],
    );
    const key = `${JSON.stringify(filter)}#${version}`;

    const [loaded, setLoaded] = useState<Loaded | null>(null);
    const [failure, setFailure] = useState<{ key: string; message: string } | null>(null);
    const [loadingMore, setLoadingMore] = useState(false);
    const [retry, setRetry] = useState(0);

    useEffect(() => {
        let cancelled = false;
        transactionsApi.list({ ...filter, page: 0, size: PAGE_SIZE }).then(
            page => {
                if (!cancelled) {
                    setLoaded({ key, items: page.items, page: 0, totalPages: page.totalPages, totalItems: page.totalItems });
                }
            },
            err => {
                const message = onApiError(err);
                if (!cancelled && message) setFailure({ key, message });
            },
        );
        return () => {
            cancelled = true;
        };
    }, [filter, key, retry, onApiError]);

    const current = loaded?.key === key ? loaded : null;
    const currentFailure = failure?.key === key && !current ? failure.message : null;

    const loadMore = async () => {
        if (!current) return;
        setLoadingMore(true);
        try {
            const page = await transactionsApi.list({ ...filter, page: current.page + 1, size: PAGE_SIZE });
            setLoaded(previous =>
                previous && previous.key === key
                    ? { ...previous, items: [...previous.items, ...page.items], page: page.page, totalPages: page.totalPages }
                    : previous,
            );
        } catch (err) {
            const message = onApiError(err);
            if (message) setFailure({ key, message });
        } finally {
            setLoadingMore(false);
        }
    };

    const setParam = (changes: Record<string, string | null>) =>
        setParams(
            previous => {
                const next = new URLSearchParams(previous);
                for (const [name, value] of Object.entries(changes)) {
                    if (value) next.set(name, value);
                    else next.delete(name);
                }
                return next;
            },
            { replace: true },
        );

    const activeFilters = [period !== 'all', accountId, categoryId, tag, kind].filter(Boolean).length;
    const categoryIndex = useMemo(() => indexCategories(categories), [categories]);
    const accountById = useMemo(() => new Map((accounts ?? []).map(a => [a.id, a])), [accounts]);
    const accountFilter = accountId ? Number(accountId) : undefined;

    const filters = (
        <SimpleGrid cols={{ base: 1, xs: 2, md: 3 }} spacing="sm">
            <Select
                label={t('transactions.period')}
                data={PERIODS.map(value => ({ value, label: t(`transactions.periods.${value}`) }))}
                value={period}
                allowDeselect={false}
                onChange={value =>
                    setParam(
                        value === 'custom'
                            ? { period: value, from: from ?? null, to: to ?? null }
                            : { period: value === 'all' ? null : value, from: null, to: null },
                    )
                }
            />
            {period === 'custom' && (
                <DatePickerInput
                    type="range"
                    label={t('transactions.range')}
                    valueFormat="DD/MM/YYYY"
                    allowSingleDateInRange
                    value={[params.get('from'), params.get('to')]}
                    onChange={([start, end]) => setParam({ from: start, to: end })}
                    clearable
                />
            )}
            <Select
                label={t('transactions.account')}
                placeholder={t('common.all')}
                data={(accounts ?? []).map(a => ({ value: String(a.id), label: a.name }))}
                value={accountId}
                onChange={value => setParam({ accountId: value })}
                clearable
                searchable
            />
            <Select
                label={t('transactions.category')}
                placeholder={t('common.all')}
                data={categoryOptions(categories)}
                value={categoryId}
                onChange={value => setParam({ categoryId: value })}
                clearable
                searchable
            />
            <Select
                label={t('transactions.tag')}
                placeholder={t('common.all')}
                data={(tags ?? []).map(item => item.name)}
                value={tag}
                onChange={value => setParam({ tag: value })}
                clearable
                searchable
            />
            <Select
                label={t('transactions.kind')}
                placeholder={t('common.all')}
                data={TRANSACTION_KINDS.map(value => ({ value, label: t(`kinds.${value}`) }))}
                value={kind}
                onChange={value => setParam({ kind: value })}
                clearable
            />
        </SimpleGrid>
    );

    return (
        <>
            <PageHeader title={t('transactions.title')}>
                <Button leftSection={<IconPlus size={18} />} onClick={() => quickAdd.open()} visibleFrom="sm">
                    {t('quickAdd.button')}
                </Button>
            </PageHeader>
            <SectionTabs section="transactions" />

            <Card withBorder mb="md" p="sm">
                <Stack gap="sm">
                    <Group gap="xs" wrap="nowrap">
                        <TextInput
                            flex={1}
                            leftSection={<IconSearch size={16} />}
                            placeholder={t('transactions.searchPlaceholder')}
                            aria-label={t('transactions.search')}
                            value={search}
                            onChange={e => setSearch(e.currentTarget.value)}
                            rightSection={
                                search ? (
                                    <UnstyledButton aria-label={t('common.clear')} onClick={() => setSearch('')}>
                                        <IconX size={14} />
                                    </UnstyledButton>
                                ) : null
                            }
                        />
                        <Indicator label={activeFilters} size={16} disabled={activeFilters === 0} offset={4}>
                            <Button
                                variant={filtersOpen ? 'light' : 'default'}
                                leftSection={<IconFilter size={16} />}
                                onClick={toggleFilters}
                                aria-expanded={filtersOpen}
                                aria-controls="transaction-filters"
                            >
                                {t('transactions.filters')}
                            </Button>
                        </Indicator>
                    </Group>
                    <Collapse expanded={filtersOpen} id="transaction-filters">
                        <Stack gap="sm">
                            {filters}
                            {activeFilters > 0 && (
                                <Button
                                    variant="subtle"
                                    size="compact-sm"
                                    leftSection={<IconAdjustments size={14} />}
                                    style={{ alignSelf: 'flex-start' }}
                                    onClick={() => setParams({}, { replace: true })}
                                >
                                    {t('transactions.clearFilters')}
                                </Button>
                            )}
                        </Stack>
                    </Collapse>
                </Stack>
            </Card>

            {refsError && <ErrorAlert message={refsError} />}
            {currentFailure && <ErrorAlert message={currentFailure} onRetry={() => {
                setFailure(null);
                setRetry(r => r + 1);
            }} />}
            {!current && !currentFailure && <LoadingState />}
            {current && current.items.length === 0 && (
                <Empty
                    title={activeFilters > 0 || debouncedSearch ? t('transactions.emptyFiltered') : t('transactions.empty')}
                    description={activeFilters > 0 || debouncedSearch ? undefined : t('transactions.emptyHint')}
                >
                    <Button leftSection={<IconPlus size={16} />} onClick={() => quickAdd.open()}>
                        {t('quickAdd.button')}
                    </Button>
                </Empty>
            )}
            {current && current.items.length > 0 && (
                <Stack gap="md">
                    {groupByDay(current.items).map(([day, items]) => (
                        <DayGroup
                            key={day}
                            day={day}
                            items={items}
                            fmt={fmt}
                            accountFilter={accountFilter}
                            renderRow={transaction => (
                                <TransactionRow
                                    key={transaction.id}
                                    transaction={transaction}
                                    fmt={fmt}
                                    category={transaction.categoryId == null ? undefined : categoryIndex.get(transaction.categoryId)}
                                    accountById={accountById}
                                    accountFilter={accountFilter}
                                    onEdit={() => quickAdd.open(transaction)}
                                />
                            )}
                        />
                    ))}
                    <Stack align="center" gap={4}>
                        <Text size="sm" c="dimmed">
                            {t('transactions.count', { shown: current.items.length, count: current.totalItems })}
                        </Text>
                        {current.page + 1 < current.totalPages && (
                            <Button variant="light" onClick={() => void loadMore()} loading={loadingMore}>
                                {t('transactions.loadMore')}
                            </Button>
                        )}
                    </Stack>
                </Stack>
            )}
        </>
    );
}

function groupByDay(items: Transaction[]): [string, Transaction[]][] {
    const groups: [string, Transaction[]][] = [];
    for (const item of items) {
        const last = groups[groups.length - 1];
        if (last && last[0] === item.date) last[1].push(item);
        else groups.push([item.date, [item]]);
    }
    return groups;
}

function DayGroup({
    day,
    items,
    fmt,
    accountFilter,
    renderRow,
}: {
    day: string;
    items: Transaction[];
    fmt: Formatters;
    accountFilter: number | undefined;
    renderRow: (transaction: Transaction) => ReactNode;
}) {
    const currencies = new Set(items.map(i => i.currency));
    const signed = items.map(i => signedAmount(i, accountFilter)).filter((v): v is number => v != null);
    const net = currencies.size === 1 && signed.length > 0 ? signed.reduce((a, b) => a + b, 0) : null;
    return (
        <Box component="section" aria-label={fmt.day(day)}>
            <Group justify="space-between" px={4} mb={4}>
                <Text size="sm" fw={600} c="dimmed" tt="capitalize">
                    {fmt.day(day)}
                </Text>
                {net != null && (
                    <Text size="sm" c="dimmed">
                        {fmt.signedMoney(Math.round(net * 100) / 100, items[0].currency)}
                    </Text>
                )}
            </Group>
            <Card withBorder p={0}>
                {items.map((item, index) => (
                    <Box key={item.id}>
                        {index > 0 && <Divider />}
                        {renderRow(item)}
                    </Box>
                ))}
            </Card>
        </Box>
    );
}

function accountText(transaction: Transaction, accountById: Map<number, Account>) {
    const name = (id: number | null) => (id == null ? null : (accountById.get(id)?.name ?? `#${id}`));
    const from = name(transaction.fromAccountId);
    const to = name(transaction.toAccountId);
    return from && to ? `${from} → ${to}` : (from ?? to ?? '');
}

function TransactionRow({
    transaction,
    fmt,
    category,
    accountById,
    accountFilter,
    onEdit,
}: {
    transaction: Transaction;
    fmt: Formatters;
    category: CategoryInfo | undefined;
    accountById: Map<number, Account>;
    accountFilter: number | undefined;
    onEdit: () => void;
}) {
    const { t } = useTranslation();
    const trade = isTradeKind(transaction.kind);
    const amount = signedAmount(transaction, accountFilter);
    const emoji = categoryEmoji(category);
    const KindIcon = KIND_ICONS[transaction.kind];
    const title = category
        ? category.parent
            ? `${category.parent.name} › ${category.category.name}`
            : category.category.name
        : t(`kinds.${transaction.kind}`);
    const details = [visibleNote(transaction), accountText(transaction, accountById)].filter(Boolean).join(' · ');

    const content = (
        <Group wrap="nowrap" gap="sm" px="sm" py={10} align="center">
            <ThemeIcon
                size={40}
                radius="xl"
                variant="light"
                color={emoji ? 'gray' : transaction.kind === 'TRANSFER' ? 'blue' : trade ? 'grape' : 'gray'}
                aria-hidden
            >
                {emoji ? <Text fz={20}>{emoji}</Text> : <KindIcon size={20} />}
            </ThemeIcon>
            <Box flex={1} miw={0}>
                <Group gap={6} wrap="nowrap">
                    <Text fw={600} truncate>
                        {title}
                    </Text>
                    {(category || trade) && (
                        <Badge size="xs" variant="light" color={trade ? 'grape' : 'gray'} style={{ flexShrink: 0 }}>
                            {t(`kinds.${transaction.kind}`)}
                        </Badge>
                    )}
                    {transaction.recurring && (
                        <Badge size="xs" variant="light" color="indigo" style={{ flexShrink: 0 }}>
                            {t('transactions.recurringBadge')}
                        </Badge>
                    )}
                </Group>
                {details && (
                    <Text size="sm" c="dimmed" truncate>
                        {details}
                    </Text>
                )}
                {transaction.tags.length > 0 && (
                    <Group gap={4} mt={2}>
                        {transaction.tags.map(name => (
                            <Badge key={name} size="xs" variant="outline" radius="sm" tt="none">
                                #{name}
                            </Badge>
                        ))}
                    </Group>
                )}
            </Box>
            <Text fw={700} c={amount == null ? undefined : amount < 0 ? 'red' : 'teal'} style={{ whiteSpace: 'nowrap' }}>
                {amount == null ? fmt.money(transaction.amount, transaction.currency) : fmt.signedMoney(amount, transaction.currency)}
            </Text>
        </Group>
    );

    if (trade) {
        return (
            <UnstyledButton
                component={Link}
                to={transaction.tradeId != null ? `${PATHS.investments}?trade=${transaction.tradeId}` : PATHS.investments}
                w="100%"
                title={t('transactions.tradeReadOnly')}
                aria-label={`${title}, ${fmt.money(transaction.amount, transaction.currency)}. ${t('transactions.tradeReadOnly')}`}
            >
                {content}
            </UnstyledButton>
        );
    }
    return (
        <UnstyledButton onClick={onEdit} w="100%" aria-label={`${t('common.edit')}: ${title}, ${fmt.money(transaction.amount, transaction.currency)}, ${details}`}>
            {content}
        </UnstyledButton>
    );
}

import { useCallback, useMemo, useState, type FormEvent } from 'react';
import {
    ActionIcon,
    Alert,
    Badge,
    Button,
    Card,
    Code,
    Group,
    Menu,
    Modal,
    NumberInput,
    SegmentedControl,
    Select,
    SimpleGrid,
    Stack,
    Table,
    Text,
    TextInput,
    Textarea,
    Title,
    VisuallyHidden,
} from '@mantine/core';
import { useMediaQuery } from '@mantine/hooks';
import { modals } from '@mantine/modals';
import { notifications } from '@mantine/notifications';
import { IconCheck, IconDotsVertical, IconPencil, IconPlus, IconTrash, IconWand, IconX } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { categoryRulesApi } from '../../api/categoryRules';
import { errorCode } from '../../api/client';
import { useData } from '../../context/data';
import { useFormError } from '../../hooks/useApiError';
import { useLoad } from '../../hooks/useLoad';
import { RULE_MATCHES, type CategoryRule, type CategoryRuleRequest, type RuleMatch } from '../../types/bankImport';
import { testRule } from '../../utils/bankReview';
import { categoryEmoji, categoryOptions, categoryPath, indexCategories } from '../../utils/categories';
import { useFormat } from '../../utils/format';
import { NUMERIC_CELL } from '../charts/style';
import { Empty, ErrorAlert, LoadingState } from '../states';

type RuleKind = 'ANY' | 'EXPENSE' | 'INCOME';

const kindOf = (rule: Pick<CategoryRule, 'kind'>): RuleKind => rule.kind ?? 'ANY';

/**
 * Category rules (Categorie → Regole): the bank import tries them in the listed order (priority, then hits) to suggest
 * a category. Learned ones come from "remember" in the review.
 */
/** Problems about the pattern, shown on its field: an invalid REGEX, a back-reference, the same rule again. */
const PATTERN_ERRORS = new Set(['RULE_INVALID_REGEX', 'RULE_BACKREFERENCE', 'RULE_DUPLICATE']);

export function CategoryRules() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const toFormError = useFormError();
    const isMobile = useMediaQuery('(max-width: 48em)');
    const { categories } = useData();
    const index = useMemo(() => indexCategories(categories), [categories]);
    const load = useCallback(() => categoryRulesApi.list(), []);
    const { data: rules, error, loading, reload } = useLoad(load);
    const [editing, setEditing] = useState<CategoryRule | 'new' | null>(null);

    const categoryLabel = (id: number) => {
        const info = index.get(id);
        if (!info) return `#${id}`;
        const emoji = categoryEmoji(info);
        return emoji ? `${emoji} ${categoryPath(info)}` : categoryPath(info);
    };

    const confirmDelete = (rule: CategoryRule) =>
        modals.openConfirmModal({
            title: t('rules.deleteTitle'),
            children: <Text size="sm">{t('rules.deleteConfirm', { pattern: rule.pattern })}</Text>,
            labels: { confirm: t('common.delete'), cancel: t('common.cancel') },
            confirmProps: { color: 'red' },
            onConfirm: async () => {
                try {
                    await categoryRulesApi.delete(rule.id);
                    reload();
                    notifications.show({ message: t('rules.deleted', { pattern: rule.pattern }), color: 'gray' });
                } catch (err) {
                    const result = toFormError(err);
                    if (result) notifications.show({ message: result.message, color: 'red' });
                }
            },
        });

    const menu = (rule: CategoryRule) => (
        <Menu position="bottom-end" withinPortal>
            <Menu.Target>
                <ActionIcon variant="subtle" color="gray" aria-label={t('rules.actionsFor', { pattern: rule.pattern })}>
                    <IconDotsVertical size={18} />
                </ActionIcon>
            </Menu.Target>
            <Menu.Dropdown>
                <Menu.Item leftSection={<IconPencil size={16} />} onClick={() => setEditing(rule)}>
                    {t('common.edit')}
                </Menu.Item>
                <Menu.Item color="red" leftSection={<IconTrash size={16} />} onClick={() => confirmDelete(rule)}>
                    {t('common.delete')}
                </Menu.Item>
            </Menu.Dropdown>
        </Menu>
    );

    const used = (rule: CategoryRule) =>
        rule.hits > 0
            ? t('rules.used', { count: rule.hits, date: fmt.dateTime(rule.lastUsedAt) })
            : t('rules.neverUsed');

    return (
        <Stack gap="md">
            <Group justify="space-between" align="flex-start" wrap="wrap">
                <Text size="sm" c="dimmed" maw={640}>
                    {t('rules.intro')}
                </Text>
                <Button leftSection={<IconPlus size={18} />} onClick={() => setEditing('new')}>
                    {t('rules.add')}
                </Button>
            </Group>
            {error && <ErrorAlert message={error} onRetry={reload} />}
            {loading && !rules && <LoadingState />}
            {rules && rules.length === 0 && <Empty title={t('rules.empty')} description={t('rules.emptyHint')} icon={<IconWand size={32} stroke={1.5} />} />}
            {rules && rules.length > 0 && isMobile && (
                <Stack gap="xs">
                    {rules.map(rule => (
                        <Card key={rule.id} withBorder padding="sm">
                            <Group justify="space-between" wrap="nowrap" align="flex-start">
                                <Stack gap={4} miw={0}>
                                    <Group gap={6} wrap="wrap">
                                        <Code style={{ overflowWrap: 'anywhere' }}>{rule.pattern}</Code>
                                        <Badge size="xs" variant="light">
                                            {t(`rules.match.${rule.match}`)}
                                        </Badge>
                                    </Group>
                                    <Text size="sm">→ {categoryLabel(rule.categoryId)}</Text>
                                    <Text size="xs" c="dimmed">
                                        {t(`rules.kinds.${kindOf(rule)}`)} · {t('rules.priorityShort', { value: rule.priority })} · {used(rule)}
                                    </Text>
                                </Stack>
                                {menu(rule)}
                            </Group>
                        </Card>
                    ))}
                </Stack>
            )}
            {rules && rules.length > 0 && !isMobile && (
                <Table.ScrollContainer minWidth={760}>
                    <Table verticalSpacing="xs" highlightOnHover>
                        <Table.Thead>
                            <Table.Tr>
                                <Table.Th>{t('rules.pattern')}</Table.Th>
                                <Table.Th>{t('rules.matchLabel')}</Table.Th>
                                <Table.Th>{t('rules.category')}</Table.Th>
                                <Table.Th>{t('rules.kind')}</Table.Th>
                                <Table.Th style={NUMERIC_CELL}>{t('rules.priority')}</Table.Th>
                                <Table.Th style={NUMERIC_CELL}>{t('rules.hits')}</Table.Th>
                                <Table.Th>{t('rules.lastUsed')}</Table.Th>
                                <Table.Th w={48}>
                                    <VisuallyHidden>{t('common.actions')}</VisuallyHidden>
                                </Table.Th>
                            </Table.Tr>
                        </Table.Thead>
                        <Table.Tbody>
                            {rules.map(rule => (
                                <Table.Tr key={rule.id}>
                                    <Table.Td maw={280}>
                                        <Code style={{ overflowWrap: 'anywhere' }}>{rule.pattern}</Code>
                                    </Table.Td>
                                    <Table.Td>
                                        <Badge size="sm" variant="light">
                                            {t(`rules.match.${rule.match}`)}
                                        </Badge>
                                    </Table.Td>
                                    <Table.Td>{categoryLabel(rule.categoryId)}</Table.Td>
                                    <Table.Td>{t(`rules.kinds.${kindOf(rule)}`)}</Table.Td>
                                    <Table.Td style={NUMERIC_CELL}>{rule.priority}</Table.Td>
                                    <Table.Td style={NUMERIC_CELL}>{rule.hits}</Table.Td>
                                    <Table.Td>{rule.lastUsedAt ? fmt.dateTime(rule.lastUsedAt) : '—'}</Table.Td>
                                    <Table.Td>{menu(rule)}</Table.Td>
                                </Table.Tr>
                            ))}
                        </Table.Tbody>
                    </Table>
                </Table.ScrollContainer>
            )}
            {rules && rules.length > 0 && <WhichRule rules={rules} categoryLabel={categoryLabel} />}
            <Modal
                opened={editing !== null}
                onClose={() => setEditing(null)}
                title={editing === 'new' ? t('rules.add') : t('rules.edit')}
                size="lg"
            >
                {editing !== null && (
                    <RuleForm
                        key={editing === 'new' ? 'new' : editing.id}
                        rule={editing === 'new' ? undefined : editing}
                        onDone={() => {
                            setEditing(null);
                            reload();
                        }}
                    />
                )}
            </Modal>
        </Stack>
    );
}

/** "Which rule applies to this text?": the first matching rule in the order the import tries them. */
function WhichRule({ rules, categoryLabel }: { rules: CategoryRule[]; categoryLabel: (id: number) => string }) {
    const { t } = useTranslation();
    const [text, setText] = useState('');
    const [kind, setKind] = useState<'EXPENSE' | 'INCOME'>('EXPENSE');
    const first = text.trim()
        ? rules.find(rule => {
              if (rule.kind && rule.kind !== kind) return false;
              const result = testRule(rule.pattern, rule.match, text);
              return result.ok && result.matches;
          })
        : undefined;
    return (
        <Card withBorder component="section">
            <Stack gap="xs">
                <Title order={2} size="h5">
                    {t('rules.which.title')}
                </Title>
                <Group align="flex-end" wrap="wrap" gap="sm">
                    <TextInput
                        label={t('rules.which.text')}
                        placeholder={t('rules.which.placeholder')}
                        value={text}
                        onChange={e => setText(e.currentTarget.value)}
                        style={{ flex: 1, minWidth: 220 }}
                    />
                    <SegmentedControl
                        value={kind}
                        onChange={value => setKind(value === 'INCOME' ? 'INCOME' : 'EXPENSE')}
                        data={[
                            { value: 'EXPENSE', label: t('kinds.EXPENSE') },
                            { value: 'INCOME', label: t('kinds.INCOME') },
                        ]}
                        aria-label={t('rules.kind')}
                    />
                </Group>
                {text.trim() && (
                    <Text size="sm" role="status">
                        {first
                            ? t('rules.which.match', { pattern: first.pattern, category: categoryLabel(first.categoryId) })
                            : t('rules.which.none')}
                    </Text>
                )}
                <Text size="xs" c="dimmed">
                    {t('rules.which.note')}
                </Text>
            </Stack>
        </Card>
    );
}

function RuleForm({ rule, onDone }: { rule?: CategoryRule; onDone: () => void }) {
    const { t } = useTranslation();
    const { categories } = useData();
    const toFormError = useFormError();
    const [pattern, setPattern] = useState(rule?.pattern ?? '');
    const [match, setMatch] = useState<RuleMatch>(rule?.match ?? 'CONTAINS');
    const [categoryId, setCategoryId] = useState<string | null>(rule ? String(rule.categoryId) : null);
    const [kind, setKind] = useState<RuleKind>(rule ? kindOf(rule) : 'ANY');
    const [priority, setPriority] = useState<number>(rule?.priority ?? 0);
    const [samples, setSamples] = useState('');
    const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
    const [formError, setFormError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);

    const lines = samples.split('\n').filter(line => line.trim() !== '');
    const results = pattern.trim() ? lines.map(line => ({ line, result: testRule(pattern, match, line) })) : [];
    const regexProblem = match === 'REGEX' && pattern.trim() ? testRule(pattern, match, '') : null;
    const clientRegexError =
        regexProblem && !regexProblem.ok
            ? regexProblem.error === 'backReference'
                ? t('rules.backReference')
                : t('rules.invalidRegex', { detail: regexProblem.detail ?? '' })
            : undefined;

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        setFormError(null);
        const errors: Record<string, string> = {};
        if (!pattern.trim()) errors.pattern = t('bankImport.mapping.required');
        if (!categoryId) errors.categoryId = t('bankImport.mapping.required');
        setFieldErrors(errors);
        if (Object.keys(errors).length > 0) return;
        const body: CategoryRuleRequest = {
            pattern: pattern.trim(),
            match,
            categoryId: Number(categoryId),
            kind: kind === 'ANY' ? null : kind,
            priority,
        };
        setBusy(true);
        try {
            if (rule) await categoryRulesApi.update(rule.id, body);
            else await categoryRulesApi.create(body);
            notifications.show({ message: t('rules.saved', { pattern: body.pattern }), color: 'teal' });
            onDone();
        } catch (err) {
            const result = toFormError(err);
            if (!result) return;
            if (Object.keys(result.fieldErrors).length > 0) {
                setFieldErrors(result.fieldErrors);
                setFormError(t('errors.checkFields'));
            } else if (PATTERN_ERRORS.has(errorCode(err) ?? '')) {
                setFieldErrors({ pattern: result.message });
            } else {
                setFormError(result.message);
            }
        } finally {
            setBusy(false);
        }
    };

    return (
        <form onSubmit={submit} noValidate>
            <Stack gap="sm">
                <TextInput
                    data-autofocus
                    label={t('rules.pattern')}
                    description={t(`rules.matchHint.${match}`)}
                    required
                    maxLength={255}
                    value={pattern}
                    onChange={e => {
                        setPattern(e.currentTarget.value);
                        setFieldErrors(errors => {
                            const rest = { ...errors };
                            delete rest.pattern;
                            return rest;
                        });
                    }}
                    error={fieldErrors.pattern ?? clientRegexError}
                    ff={match === 'REGEX' ? 'monospace' : undefined}
                />
                <Stack gap={4}>
                    <Text size="sm" fw={500}>
                        {t('rules.matchLabel')}
                    </Text>
                    <SegmentedControl
                        value={match}
                        onChange={value => setMatch(value as RuleMatch)}
                        data={RULE_MATCHES.map(m => ({ value: m, label: t(`rules.match.${m}`) }))}
                    />
                </Stack>
                <SimpleGrid cols={{ base: 1, xs: 2 }} spacing="sm">
                    <Select
                        label={t('rules.category')}
                        required
                        searchable
                        data={categoryOptions(categories)}
                        value={categoryId}
                        onChange={setCategoryId}
                        error={fieldErrors.categoryId}
                    />
                    <Select
                        label={t('rules.kind')}
                        data={(['ANY', 'EXPENSE', 'INCOME'] as RuleKind[]).map(k => ({ value: k, label: t(`rules.kinds.${k}`) }))}
                        value={kind}
                        onChange={value => setKind((value as RuleKind | null) ?? 'ANY')}
                        allowDeselect={false}
                        error={fieldErrors.kind}
                    />
                </SimpleGrid>
                <NumberInput
                    label={t('rules.priority')}
                    description={t('rules.priorityHint')}
                    min={-1000}
                    max={1000}
                    allowDecimal={false}
                    value={priority}
                    onChange={value => setPriority(typeof value === 'number' ? value : 0)}
                    error={fieldErrors.priority}
                    maw={200}
                />

                <Card withBorder padding="sm" bg="var(--mantine-color-default-hover)">
                    <Stack gap="xs">
                        <Text size="sm" fw={600}>
                            {t('rules.test.title')}
                        </Text>
                        <Textarea
                            aria-label={t('rules.test.title')}
                            placeholder={t('rules.test.placeholder')}
                            autosize
                            minRows={2}
                            maxRows={6}
                            value={samples}
                            onChange={e => setSamples(e.currentTarget.value)}
                        />
                        {results.length > 0 && (
                            <Stack gap={2} role="status">
                                {results.map(({ line, result }, i) => (
                                    <Group key={i} gap={6} wrap="nowrap">
                                        {result.ok && result.matches ? (
                                            <IconCheck size={14} color="var(--mantine-color-teal-filled)" aria-hidden />
                                        ) : (
                                            <IconX size={14} color="var(--mantine-color-dimmed)" aria-hidden />
                                        )}
                                        <Text size="sm" truncate>
                                            {line}
                                        </Text>
                                        <Text size="xs" c={result.ok && result.matches ? 'teal' : 'dimmed'} style={{ flexShrink: 0 }}>
                                            {result.ok ? (result.matches ? t('rules.test.matches') : t('rules.test.noMatch')) : t('rules.test.invalid')}
                                        </Text>
                                    </Group>
                                ))}
                            </Stack>
                        )}
                        {match === 'REGEX' && (
                            <Text size="xs" c="dimmed">
                                {t('rules.test.regexNote')}
                            </Text>
                        )}
                    </Stack>
                </Card>

                {formError && (
                    <Alert color="red" variant="light">
                        {formError}
                    </Alert>
                )}
                <Group justify="flex-end">
                    <Button variant="default" onClick={onDone} disabled={busy}>
                        {t('common.cancel')}
                    </Button>
                    <Button type="submit" loading={busy}>
                        {t('common.save')}
                    </Button>
                </Group>
            </Stack>
        </form>
    );
}

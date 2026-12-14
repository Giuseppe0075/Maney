import { useState, type FormEvent } from 'react';
import { Link, Navigate, useNavigate, useParams } from 'react-router-dom';
import {
    ActionIcon,
    Alert,
    Box,
    Button,
    Card,
    Divider,
    Group,
    Menu,
    Modal,
    Popover,
    Select,
    SimpleGrid,
    Stack,
    Tabs,
    Text,
    Textarea,
    TextInput,
    UnstyledButton,
} from '@mantine/core';
import { modals } from '@mantine/modals';
import { notifications } from '@mantine/notifications';
import {
    IconCategory,
    IconDotsVertical,
    IconList,
    IconMoodSmile,
    IconPencil,
    IconPlus,
    IconSubtask,
    IconTag,
    IconTrash,
    IconWand,
} from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { categoriesApi } from '../api/categories';
import { CategoryRules } from '../components/bankimport/CategoryRules';
import { errorCode } from '../api/client';
import { tagsApi } from '../api/tags';
import { PATHS } from '../components/layout/nav';
import { Empty, ErrorAlert, LoadingState, PageHeader } from '../components/states';
import { useData } from '../context/data';
import { useFormError } from '../hooks/useApiError';
import type { Category, CategoryRequest, Tag } from '../types/ledger';

/** A short palette for the emoji picker; any emoji can also be typed or pasted. */
const EMOJIS = [
    '🛒', '🍸', '🍕', '☕', '🍽️', '🥖', '🏠', '🔌', '💡', '🚰', '🧹', '🛋️',
    '🚙', '⛽', '🅿️', '🚊', '🚕', '✈️', '🏨', '🧳', '🎾', '🏋️', '⚽', '🚴',
    '👕', '👟', '💇', '💊', '⚕️', '🦷', '🎁', '🎉', '🎭', '🎬', '🎮', '📚',
    '💻', '📱', '🔁', '📦', '🐶', '👶', '🎓', '🏦', '💼', '💰', '📈', '🧾',
    '💳', '🔧', '🌱', '❤️', '🎵', '🏥', '🛡️', '💸', '🍷', '🍔', '🧸', '🗂️',
];

/** The API's limit for a category's hint for Jev (CategoryRequest.java). */
const MAX_HINT_LENGTH = 500;

const TABS = ['categories', 'tags', 'rules'] as const;
type CategoriesTab = (typeof TABS)[number];

/** Categories, tags and rules; each tab has its own address (`/categories`, `/categories/tags`, `/categories/rules`). */
export function CategoriesPage() {
    const { t } = useTranslation();
    const { tab: tabParam } = useParams();
    const navigate = useNavigate();
    const tab: CategoriesTab = TABS.find(name => name === tabParam) ?? 'categories';
    if (tabParam !== undefined && tabParam !== tab) return <Navigate to={PATHS.categories} replace />;
    return (
        <>
            <PageHeader title={t('categories.title')} />
            <Tabs
                value={tab}
                onChange={value => navigate(value && value !== 'categories' ? `${PATHS.categories}/${value}` : PATHS.categories)}
                keepMounted={false}
            >
                <Tabs.List mb="md">
                    <Tabs.Tab value="categories" leftSection={<IconCategory size={16} />}>
                        {t('categories.tabCategories')}
                    </Tabs.Tab>
                    <Tabs.Tab value="tags" leftSection={<IconTag size={16} />}>
                        {t('categories.tabTags')}
                    </Tabs.Tab>
                    <Tabs.Tab value="rules" leftSection={<IconWand size={16} />}>
                        {t('categories.tabRules')}
                    </Tabs.Tab>
                </Tabs.List>
                <Tabs.Panel value="categories">
                    <CategoryTree />
                </Tabs.Panel>
                <Tabs.Panel value="tags">
                    <TagList />
                </Tabs.Panel>
                <Tabs.Panel value="rules">
                    <CategoryRules />
                </Tabs.Panel>
            </Tabs>
        </>
    );
}

type Editing = { category?: Category; parentId: number | null } | null;

function CategoryTree() {
    const { t } = useTranslation();
    const { categories, error, refresh, changed } = useData();
    const [editing, setEditing] = useState<Editing>(null);
    const toFormError = useFormError();

    const confirmDelete = (category: Category) =>
        modals.openConfirmModal({
            title: t('categories.deleteTitle'),
            children: <Text size="sm">{t('categories.deleteConfirm', { name: category.name })}</Text>,
            labels: { confirm: t('common.delete'), cancel: t('common.cancel') },
            confirmProps: { color: 'red' },
            onConfirm: async () => {
                try {
                    await categoriesApi.delete(category.id);
                    changed();
                    notifications.show({ message: t('categories.deleted', { name: category.name }), color: 'gray' });
                } catch (err) {
                    const code = errorCode(err);
                    if (code === 'CATEGORY_IN_USE' || code === 'CATEGORY_HAS_SUBCATEGORIES') {
                        notifications.show({
                            title: t('categories.cannotDelete', { name: category.name }),
                            message: t(`errors.codes.${code}`),
                            color: 'red',
                            autoClose: 10000,
                        });
                        return;
                    }
                    const result = toFormError(err);
                    if (result) notifications.show({ message: result.message, color: 'red' });
                }
            },
        });

    const row = (category: Category, parent: Category | null) => (
        <Group key={category.id} justify="space-between" wrap="nowrap" px="sm" py={8} pl={parent ? 'xl' : 'sm'}>
            <Group gap="sm" wrap="nowrap" miw={0}>
                <Text fz={parent ? 18 : 22} w={28} ta="center" aria-hidden>
                    {category.emoji ?? (parent ? '·' : '🏷️')}
                </Text>
                <Box miw={0}>
                    <Text fw={parent ? 400 : 600} truncate>
                        {category.name}
                    </Text>
                    {!parent && category.children.length > 0 && (
                        <Text size="xs" c="dimmed">
                            {t('categories.subcount', { count: category.children.length })}
                        </Text>
                    )}
                </Box>
            </Group>
            <Menu position="bottom-end" withinPortal>
                <Menu.Target>
                    <ActionIcon variant="subtle" color="gray" aria-label={t('categories.actionsFor', { name: category.name })}>
                        <IconDotsVertical size={18} />
                    </ActionIcon>
                </Menu.Target>
                <Menu.Dropdown>
                    <Menu.Item leftSection={<IconPencil size={16} />} onClick={() => setEditing({ category, parentId: category.parentId })}>
                        {t('common.edit')}
                    </Menu.Item>
                    {!parent && (
                        <Menu.Item leftSection={<IconSubtask size={16} />} onClick={() => setEditing({ parentId: category.id })}>
                            {t('categories.addSub')}
                        </Menu.Item>
                    )}
                    <Menu.Item leftSection={<IconList size={16} />} component={Link} to={`${PATHS.transactions}?categoryId=${category.id}`}>
                        {t('categories.transactions')}
                    </Menu.Item>
                    <Menu.Divider />
                    <Menu.Item color="red" leftSection={<IconTrash size={16} />} onClick={() => confirmDelete(category)}>
                        {t('common.delete')}
                    </Menu.Item>
                </Menu.Dropdown>
            </Menu>
        </Group>
    );

    return (
        <>
            <Group justify="flex-end" mb="sm">
                <Button leftSection={<IconPlus size={18} />} onClick={() => setEditing({ parentId: null })}>
                    {t('categories.add')}
                </Button>
            </Group>
            {error && <ErrorAlert message={error} onRetry={refresh} />}
            {!categories && !error && <LoadingState />}
            {categories && categories.length === 0 && <Empty title={t('categories.empty')} icon={<IconCategory size={32} stroke={1.5} />} />}
            {categories && categories.length > 0 && (
                <Card withBorder p={0}>
                    {categories.map((top, index) => (
                        <Box key={top.id}>
                            {index > 0 && <Divider />}
                            {row(top, null)}
                            {top.children.map(child => row(child, top))}
                        </Box>
                    ))}
                </Card>
            )}
            <Modal
                opened={editing !== null}
                onClose={() => setEditing(null)}
                title={editing?.category ? t('categories.edit') : editing?.parentId ? t('categories.addSub') : t('categories.add')}
            >
                {editing && (
                    <CategoryForm
                        key={editing.category?.id ?? `new-${editing.parentId}`}
                        category={editing.category}
                        parentId={editing.parentId}
                        tree={categories ?? []}
                        onDone={() => setEditing(null)}
                    />
                )}
            </Modal>
        </>
    );
}

function EmojiPicker({ value, onChange }: { value: string; onChange: (emoji: string) => void }) {
    const { t } = useTranslation();
    const [opened, setOpened] = useState(false);
    return (
        <Popover opened={opened} onChange={setOpened} position="bottom-start" withinPortal trapFocus>
            <Popover.Target>
                <ActionIcon
                    variant="default"
                    size={36}
                    onClick={() => setOpened(o => !o)}
                    aria-label={t('categories.emojiPick')}
                    aria-expanded={opened}
                >
                    {value ? <Text fz={20}>{value}</Text> : <IconMoodSmile size={20} />}
                </ActionIcon>
            </Popover.Target>
            <Popover.Dropdown p="xs">
                <SimpleGrid cols={8} spacing={2} verticalSpacing={2}>
                    {EMOJIS.map(emoji => (
                        <UnstyledButton
                            key={emoji}
                            onClick={() => {
                                onChange(emoji);
                                setOpened(false);
                            }}
                            aria-label={emoji}
                            aria-pressed={emoji === value}
                            p={4}
                            fz={20}
                            ta="center"
                            style={{
                                borderRadius: 'var(--mantine-radius-sm)',
                                background: emoji === value ? 'var(--mantine-primary-color-light)' : undefined,
                            }}
                        >
                            {emoji}
                        </UnstyledButton>
                    ))}
                </SimpleGrid>
                {value && (
                    <Button
                        variant="subtle"
                        size="compact-xs"
                        mt="xs"
                        onClick={() => {
                            onChange('');
                            setOpened(false);
                        }}
                    >
                        {t('categories.noEmoji')}
                    </Button>
                )}
            </Popover.Dropdown>
        </Popover>
    );
}

function CategoryForm({
    category,
    parentId: initialParent,
    tree,
    onDone,
}: {
    category?: Category;
    parentId: number | null;
    tree: Category[];
    onDone: () => void;
}) {
    const { t } = useTranslation();
    const { changed } = useData();
    const toFormError = useFormError();
    const [name, setName] = useState(category?.name ?? '');
    const [emoji, setEmoji] = useState(category?.emoji ?? '');
    const [parentId, setParentId] = useState<string | null>(initialParent == null ? null : String(initialParent));
    const [hint, setHint] = useState(category?.hint ?? '');
    const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
    const [formError, setFormError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const hasChildren = (category?.children.length ?? 0) > 0;

    const parentOptions = tree
        .filter(c => c.id !== category?.id)
        .map(c => ({ value: String(c.id), label: c.emoji ? `${c.emoji} ${c.name}` : c.name }));

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        setFormError(null);
        setFieldErrors({});
        const body: CategoryRequest = {
            name: name.trim(),
            emoji: emoji.trim() || null,
            parentId: parentId ? Number(parentId) : null,
            hint: hint.trim() || null,
        };
        setBusy(true);
        try {
            if (category) await categoriesApi.update(category.id, body);
            else await categoriesApi.create(body);
            changed();
            notifications.show({ message: t('categories.saved', { name: body.name }), color: 'teal' });
            onDone();
        } catch (err) {
            switch (errorCode(err)) {
                case 'DUPLICATE_NAME':
                    setFieldErrors({ name: t('categories.nameConflict') });
                    return;
                case 'CATEGORY_HAS_SUBCATEGORIES':
                    setFieldErrors({ parentId: t('errors.codes.CATEGORY_HAS_SUBCATEGORIES') });
                    return;
            }
            const result = toFormError(err);
            if (result) {
                setFieldErrors(result.fieldErrors);
                setFormError(Object.keys(result.fieldErrors).length > 0 ? null : result.message);
            }
        } finally {
            setBusy(false);
        }
    };

    return (
        <form onSubmit={submit}>
            <Stack gap="sm">
                <Group align="flex-end" gap="xs" wrap="nowrap">
                    <Stack gap={4}>
                        <Text size="sm" fw={500}>
                            {t('categories.emoji')}
                        </Text>
                        <EmojiPicker value={emoji} onChange={setEmoji} />
                    </Stack>
                    <TextInput
                        data-autofocus
                        flex={1}
                        label={t('categories.name')}
                        required
                        maxLength={100}
                        value={name}
                        onChange={e => setName(e.currentTarget.value)}
                        error={fieldErrors.name}
                    />
                </Group>
                <TextInput
                    label={t('categories.emojiTyped')}
                    description={t('categories.emojiHint')}
                    maxLength={16}
                    value={emoji}
                    onChange={e => setEmoji(e.currentTarget.value)}
                    error={fieldErrors.emoji}
                />
                <Select
                    label={t('categories.parent')}
                    placeholder={t('categories.parentNone')}
                    description={hasChildren ? t('categories.parentDisabled') : undefined}
                    data={parentOptions}
                    value={parentId}
                    onChange={setParentId}
                    clearable
                    disabled={hasChildren}
                    error={fieldErrors.parentId}
                />
                <Textarea
                    label={t('categories.hint')}
                    description={t('categories.hintHelp')}
                    placeholder={t('categories.hintPlaceholder')}
                    maxLength={MAX_HINT_LENGTH}
                    autosize
                    minRows={2}
                    maxRows={6}
                    value={hint}
                    onChange={e => setHint(e.currentTarget.value)}
                    error={fieldErrors.hint}
                />
                {formError && (
                    <Alert color="red" variant="light">
                        {formError}
                    </Alert>
                )}
                <Group justify="flex-end" mt="sm">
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

function TagList() {
    const { t } = useTranslation();
    const { tags, error, refresh, changed } = useData();
    const [renaming, setRenaming] = useState<Tag | null>(null);
    const toFormError = useFormError();

    const confirmDelete = (tag: Tag) =>
        modals.openConfirmModal({
            title: t('categories.tags.deleteTitle'),
            children: <Text size="sm">{t('categories.tags.deleteConfirm', { name: tag.name })}</Text>,
            labels: { confirm: t('common.delete'), cancel: t('common.cancel') },
            confirmProps: { color: 'red' },
            onConfirm: async () => {
                try {
                    await tagsApi.delete(tag.id);
                    changed();
                    notifications.show({ message: t('categories.tags.deleted', { name: tag.name }), color: 'gray' });
                } catch (err) {
                    const result = toFormError(err);
                    if (result) notifications.show({ message: result.message, color: 'red' });
                }
            },
        });

    return (
        <>
            <Text size="sm" c="dimmed" mb="sm">
                {t('categories.tags.hint')}
            </Text>
            {error && <ErrorAlert message={error} onRetry={refresh} />}
            {!tags && !error && <LoadingState />}
            {tags && tags.length === 0 && <Empty title={t('categories.tags.empty')} icon={<IconTag size={32} stroke={1.5} />} />}
            {tags && tags.length > 0 && (
                <Card withBorder p={0}>
                    {tags.map((tag, index) => (
                        <Box key={tag.id}>
                            {index > 0 && <Divider />}
                            <Group justify="space-between" px="sm" py={8} wrap="nowrap">
                                <Text truncate>#{tag.name}</Text>
                                <Group gap={4} wrap="nowrap">
                                    <ActionIcon
                                        variant="subtle"
                                        color="gray"
                                        component={Link}
                                        to={`${PATHS.transactions}?tag=${encodeURIComponent(tag.name)}`}
                                        aria-label={t('categories.tags.transactionsOf', { name: tag.name })}
                                    >
                                        <IconList size={18} />
                                    </ActionIcon>
                                    <ActionIcon
                                        variant="subtle"
                                        color="gray"
                                        onClick={() => setRenaming(tag)}
                                        aria-label={t('categories.tags.renameTag', { name: tag.name })}
                                    >
                                        <IconPencil size={18} />
                                    </ActionIcon>
                                    <ActionIcon
                                        variant="subtle"
                                        color="red"
                                        onClick={() => confirmDelete(tag)}
                                        aria-label={t('categories.tags.deleteTag', { name: tag.name })}
                                    >
                                        <IconTrash size={18} />
                                    </ActionIcon>
                                </Group>
                            </Group>
                        </Box>
                    ))}
                </Card>
            )}
            <Modal opened={renaming !== null} onClose={() => setRenaming(null)} title={t('categories.tags.rename')}>
                {renaming && <TagForm key={renaming.id} tag={renaming} onDone={() => setRenaming(null)} />}
            </Modal>
        </>
    );
}

function TagForm({ tag, onDone }: { tag: Tag; onDone: () => void }) {
    const { t } = useTranslation();
    const { changed } = useData();
    const toFormError = useFormError();
    const [name, setName] = useState(tag.name);
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        setError(null);
        setBusy(true);
        try {
            await tagsApi.rename(tag.id, { name: name.trim() });
            changed();
            notifications.show({ message: t('categories.tags.renamed', { name: name.trim() }), color: 'teal' });
            onDone();
        } catch (err) {
            if (errorCode(err) === 'DUPLICATE_NAME') {
                setError(t('categories.tags.nameConflict'));
                return;
            }
            const result = toFormError(err);
            if (result) setError(result.fieldErrors.name ?? result.message);
        } finally {
            setBusy(false);
        }
    };

    return (
        <form onSubmit={submit}>
            <Stack gap="sm">
                <TextInput
                    data-autofocus
                    label={t('categories.tags.name')}
                    required
                    maxLength={50}
                    value={name}
                    onChange={e => setName(e.currentTarget.value)}
                    error={error}
                />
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

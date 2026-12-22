import { useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { IconList, IconPencil, IconPlus, IconSubtask, IconTrash } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { categoriesApi } from '../../api/categories';
import { ApiError } from '../../api/client';
import { tagsApi } from '../../api/tags';
import { PATHS } from '../../app/paths';
import { useCategories, useCategoryUsage, useTags } from '../../data/queries';
import { useAction } from '../../data/useAction';
import { useApiError } from '../../data/useApiError';
import { useSubmit } from '../../data/useSubmit';
import { CategoryForm } from '../../features/manage/CategoryForm';
import { Frame } from '../../features/manage/Frame';
import { Rules } from '../../features/manage/Rules';
import type { Category, Tag } from '../../types/ledger';
import { Button } from '../../ui/Button';
import { confirm } from '../../ui/confirm';
import { cx } from '../../ui/cx';
import { TextField } from '../../ui/Field';
import { Menu } from '../../ui/Menu';
import { Section } from '../../ui/Section';
import { Sheet } from '../../ui/Sheet';
import { Empty, LoadError, LoadingRows, Note } from '../../ui/States';
import { toast } from '../../ui/toast';

type Editing = { category?: Category; parentId: number | null };

export function CategoriesPage() {
    const { t } = useTranslation();
    const navigate = useNavigate();
    const showError = useApiError();
    const action = useAction();
    const { data, error, refetch } = useCategories();
    const { data: tags } = useTags();
    const usage = useCategoryUsage();
    const [editing, setEditing] = useState<Editing | null>(null);
    const [renaming, setRenaming] = useState<Tag | null>(null);

    const remove = async (category: Category) => {
        if (await confirm({ title: t('categories.deleteTitle'), message: t('categories.deleteConfirm', { name: category.name }), action: t('common.delete'), danger: true })) {
            await action.run(() => categoriesApi.delete(category.id), t('categories.deleted', { name: category.name }));
        }
    };
    const removeTag = async (tag: Tag) => {
        if (await confirm({ title: t('categories.tags.deleteTitle'), message: t('categories.tags.deleteConfirm', { name: tag.name }), action: t('common.delete'), danger: true })) {
            await action.run(() => tagsApi.delete(tag.id), t('categories.tags.deleted', { name: tag.name }));
        }
    };

    const row = (category: Category, parent: Category | null) => (
        <li key={category.id} className={cx('flex break-inside-avoid items-center gap-3 border-b border-line py-2', parent && 'pl-8')}>
            <span aria-hidden className={cx('grid shrink-0 place-items-center rounded-full bg-fill', parent ? 'size-8 text-base' : 'size-10 text-lg')}>
                {category.emoji ?? '·'}
            </span>
            <button type="button" className="min-w-0 flex-1 rounded-lg py-1 text-left" onClick={() => setEditing({ category, parentId: category.parentId })}>
                <span className={cx('block truncate', parent ? 'font-medium' : 'font-semibold')}>{category.name}</span>
                <span className="block truncate text-[0.8125rem] text-ink-2">{category.hint || (usage[category.id] ? t('manage.categories.used', { count: usage[category.id] }) : t('manage.categories.unused'))}</span>
            </button>
            <Menu
                label={t('categories.actionsFor', { name: category.name })}
                actions={[
                    { label: t('common.edit'), icon: <IconPencil size={17} />, onClick: () => setEditing({ category, parentId: category.parentId }) },
                    { label: t('categories.addSub'), icon: <IconSubtask size={17} />, hidden: parent != null, onClick: () => setEditing({ parentId: category.id }) },
                    { label: t('categories.transactions'), icon: <IconList size={17} />, onClick: () => navigate(`${PATHS.flows}?category=${category.id}`) },
                    { label: t('common.delete'), icon: <IconTrash size={17} />, danger: true, onClick: () => void remove(category) },
                ]}
            />
        </li>
    );

    return (
        <Frame
            place="categories"
            note={t('manage.categories.note')}
            action={
                <Button variant="solid" onClick={() => setEditing({ parentId: null })}>
                    <IconPlus size={18} />
                    {t('categories.add')}
                </Button>
            }
        >
            {error && !data ? (
                <LoadError message={showError(error) ?? ''} onRetry={() => void refetch()} />
            ) : !data ? (
                <LoadingRows rows={8} />
            ) : data.length === 0 ? (
                <Empty title={t('categories.empty')} />
            ) : (
                <ul className="lg:columns-2 lg:gap-16">{data.flatMap(top => [row(top, null), ...top.children.map(child => row(child, top))])}</ul>
            )}
            <Section className="mt-14" title={t('categories.tabTags')} note={t('categories.tags.hint')}>
                {!tags ? (
                    <LoadingRows rows={2} />
                ) : tags.length === 0 ? (
                    <Empty title={t('categories.tags.empty')} />
                ) : (
                    <ul className="flex flex-wrap gap-2">
                        {tags.map(tag => (
                            <li key={tag.id}>
                                <Menu
                                    label={t('categories.actionsFor', { name: tag.name })}
                                    className="bg-fill px-4 font-medium hover:bg-fill-2"
                                    trigger={`#${tag.name}`}
                                    actions={[
                                        { label: t('categories.tags.rename'), icon: <IconPencil size={17} />, onClick: () => setRenaming(tag) },
                                        { label: t('categories.transactions'), icon: <IconList size={17} />, onClick: () => navigate(`${PATHS.flows}?tag=${encodeURIComponent(tag.name)}`) },
                                        { label: t('common.delete'), icon: <IconTrash size={17} />, danger: true, onClick: () => void removeTag(tag) },
                                    ]}
                                />
                            </li>
                        ))}
                    </ul>
                )}
            </Section>
            <Rules />
            <Sheet open={editing !== null} onClose={() => setEditing(null)} title={t(editing?.category ? 'categories.edit' : editing?.parentId ? 'categories.addSub' : 'categories.add')}>
                {editing && <CategoryForm category={editing.category} parentId={editing.parentId} tree={data ?? []} onDone={() => setEditing(null)} />}
            </Sheet>
            <Sheet open={renaming !== null} onClose={() => setRenaming(null)} title={t('categories.tags.rename')}>
                {renaming && <TagForm tag={renaming} onDone={() => setRenaming(null)} />}
            </Sheet>
        </Frame>
    );
}

function TagForm({ tag, onDone }: { tag: Tag; onDone: () => void }) {
    const { t } = useTranslation();
    const form = useSubmit();
    const [name, setName] = useState(tag.name);
    const submit = async (event: FormEvent) => {
        event.preventDefault();
        const done = await form.submit(
            { name: name.trim() ? undefined : t('ui.required') },
            ['name'],
            () => tagsApi.rename(tag.id, { name: name.trim() }),
            err => (err instanceof ApiError && err.status === 409 ? { name: t('categories.tags.nameConflict') } : null),
        );
        if (!done) return;
        toast({ message: t('categories.tags.renamed', { name: name.trim() }) });
        onDone();
    };
    return (
        <form onSubmit={submit} noValidate className="grid gap-5">
            <TextField label={t('categories.tags.name')} value={name} maxLength={50} autoFocus autoComplete="off" error={form.fields.name} onChange={value => (setName(value), form.clear('name'))} />
            {form.error && <Note kind="error">{form.error}</Note>}
            <Button type="submit" variant="solid" size="lg" busy={form.busy}>
                {t('common.save')}
            </Button>
        </form>
    );
}

import { useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { categoriesApi } from '../../api/categories';
import { errorCode } from '../../api/client';
import { useSubmit } from '../../data/useSubmit';
import type { Category } from '../../types/ledger';
import { withEmoji } from '../../utils/categories';
import { Button } from '../../ui/Button';
import { ComboField, TextArea, TextField } from '../../ui/Field';
import { Note } from '../../ui/States';
import { toast } from '../../ui/toast';
import { EmojiField } from './EmojiField';

/** The API's limit for the hint (CategoryRequest.java). */
const MAX_HINT = 500;

export function CategoryForm({ category, parentId: initialParent, tree, onDone }: { category?: Category; parentId: number | null; tree: Category[]; onDone: () => void }) {
    const { t } = useTranslation();
    const form = useSubmit();
    const [name, setName] = useState(category?.name ?? '');
    const [emoji, setEmoji] = useState(category?.emoji ?? '');
    const [parentId, setParentId] = useState<string | null>(initialParent == null ? null : String(initialParent));
    const [hint, setHint] = useState(category?.hint ?? '');
    const hasChildren = (category?.children.length ?? 0) > 0;

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        const done = await form.submit(
            { name: name.trim() ? undefined : t('ui.required') },
            ['name', 'parentId', 'hint'],
            () => {
                const body = { name: name.trim(), emoji: emoji.trim() || null, parentId: parentId ? Number(parentId) : null, hint: hint.trim() || null };
                return category ? categoriesApi.update(category.id, body) : categoriesApi.create(body);
            },
            err => {
                if (errorCode(err) === 'DUPLICATE_NAME') return { name: t('categories.nameConflict') };
                if (errorCode(err) === 'CATEGORY_HAS_SUBCATEGORIES') return { parentId: t('errors.codes.CATEGORY_HAS_SUBCATEGORIES') };
                return null;
            },
        );
        if (!done) return;
        toast({ message: t('categories.saved', { name: name.trim() }) });
        onDone();
    };

    return (
        <form onSubmit={submit} noValidate className="grid gap-5">
            <div className="grid grid-cols-[auto_1fr] gap-3">
                <EmojiField value={emoji} onChange={setEmoji} />
                <TextField label={t('categories.name')} value={name} maxLength={255} autoComplete="off" autoFocus={!category} error={form.fields.name} onChange={value => (setName(value), form.clear('name'))} />
            </div>
            <ComboField
                clearable
                label={t('categories.parent')}
                hint={hasChildren ? t('categories.parentDisabled') : undefined}
                placeholder={t('categories.parentNone')}
                disabled={hasChildren}
                options={tree.filter(c => c.id !== category?.id).map(c => ({ value: String(c.id), label: withEmoji(c) }))}
                value={parentId}
                error={form.fields.parentId}
                onChange={value => (setParentId(value), form.clear('parentId'))}
            />
            <TextArea label={t('categories.hint')} hint={t('categories.hintHelp')} placeholder={t('categories.hintPlaceholder')} rows={3} maxLength={MAX_HINT} value={hint} error={form.fields.hint} onChange={setHint} />
            {form.error && <Note kind="error">{form.error}</Note>}
            <Button type="submit" variant="solid" size="lg" busy={form.busy}>
                {t('common.save')}
            </Button>
        </form>
    );
}

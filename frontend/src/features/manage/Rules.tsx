import { useState } from 'react';
import { IconArrowRight, IconPencil, IconPlus, IconTrash } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { categoryRulesApi } from '../../api/categoryRules';
import { useCategoryIndex, useRules } from '../../data/queries';
import { useAction } from '../../data/useAction';
import { useApiError } from '../../data/useApiError';
import type { CategoryRule } from '../../types/bankImport';
import { testRule } from '../../utils/bankReview';
import { categoryEmoji, categoryPath } from '../../utils/categories';
import { useFormat } from '../../utils/format';
import { Button } from '../../ui/Button';
import { confirm } from '../../ui/confirm';
import { cx } from '../../ui/cx';
import { TextField } from '../../ui/Field';
import { Menu } from '../../ui/Menu';
import { Section } from '../../ui/Section';
import { Segmented } from '../../ui/Segmented';
import { Sheet } from '../../ui/Sheet';
import { Empty, LoadError, LoadingRows } from '../../ui/States';
import { RuleForm } from './RuleForm';

const TESTED = ['EXPENSE', 'INCOME'] as const;

/** The rules in the order the import tries them. Type a description to see which one would win. */
export function Rules() {
    const { t } = useTranslation();
    const fmt = useFormat();
    const showError = useApiError();
    const action = useAction();
    const index = useCategoryIndex();
    const { data: rules, error, refetch } = useRules();
    const [editing, setEditing] = useState<CategoryRule | 'new' | null>(null);
    const [text, setText] = useState('');
    const [kind, setKind] = useState<(typeof TESTED)[number]>('EXPENSE');

    const nameOf = (id: number) => {
        const info = index.get(id);
        return info ? [categoryEmoji(info), categoryPath(info)].filter(Boolean).join(' ') : `#${id}`;
    };
    const testing = text.trim() !== '';
    const winner = testing
        ? rules?.find(rule => {
              const result = testRule(rule.pattern, rule.match, text);
              return (!rule.kind || rule.kind === kind) && result.ok && result.matches;
          })
        : undefined;
    const remove = async (rule: CategoryRule) => {
        if (await confirm({ title: t('rules.deleteTitle'), message: t('rules.deleteConfirm', { pattern: rule.pattern }), action: t('common.delete'), danger: true })) {
            await action.run(() => categoryRulesApi.delete(rule.id), t('rules.deleted', { pattern: rule.pattern }));
        }
    };

    return (
        <Section
            className="mt-14"
            title={t('manage.rules.title')}
            note={t('rules.intro')}
            action={
                <Button size="sm" onClick={() => setEditing('new')}>
                    <IconPlus size={16} />
                    {t('rules.add')}
                </Button>
            }
        >
            {error && !rules ? (
                <LoadError message={showError(error) ?? ''} onRetry={() => void refetch()} />
            ) : !rules ? (
                <LoadingRows />
            ) : rules.length === 0 ? (
                <Empty title={t('rules.empty')}>{t('rules.emptyHint')}</Empty>
            ) : (
                <>
                    <div className="mb-8 rounded-3xl bg-fill p-5">
                        <TextField className="[&_input]:bg-bg" label={t('rules.which.title')} placeholder={t('rules.which.placeholder')} value={text} onChange={setText} />
                        <div className="mt-3 flex flex-wrap items-center gap-x-4 gap-y-2">
                            <Segmented size="sm" label={t('rules.kind')} value={kind} onChange={setKind} options={TESTED.map(value => ({ value, label: t(`kinds.${value}`) }))} />
                            <p role="status" className="min-w-0 flex-1 text-sm">
                                {testing ? (winner ? t('rules.which.match', { pattern: winner.pattern, category: nameOf(winner.categoryId) }) : t('rules.which.none')) : <span className="text-ink-2">{t('rules.which.note')}</span>}
                            </p>
                        </div>
                    </div>
                    <ol>
                        {rules.map(rule => (
                            <li key={rule.id} className={cx('flex items-center gap-3 border-b border-line py-3 transition-opacity last:border-0', testing && winner !== rule && 'opacity-40')}>
                                <button type="button" onClick={() => setEditing(rule)} className="min-w-0 flex-1 rounded-lg text-left">
                                    <span className="flex flex-wrap items-center gap-x-2 gap-y-0.5 font-semibold">
                                        <span className="wrap-anywhere">{rule.match === 'REGEX' ? <code className="font-mono text-sm">{rule.pattern}</code> : rule.pattern}</span>
                                        <IconArrowRight size={16} className="shrink-0 text-ink-2" />
                                        <span>{nameOf(rule.categoryId)}</span>
                                    </span>
                                    <span className="block text-sm text-ink-2">
                                        {[
                                            t(`rules.match.${rule.match}`),
                                            rule.kind ? t(`rules.kinds.${rule.kind}`) : null,
                                            rule.priority !== 0 ? t('rules.priorityShort', { value: rule.priority }) : null,
                                            rule.hits > 0 ? t('rules.used', { count: rule.hits, date: fmt.dateTime(rule.lastUsedAt) }) : t('rules.neverUsed'),
                                        ]
                                            .filter(Boolean)
                                            .join(' · ')}
                                    </span>
                                </button>
                                <Menu
                                    label={t('rules.actionsFor', { pattern: rule.pattern })}
                                    actions={[
                                        { label: t('common.edit'), icon: <IconPencil size={17} />, onClick: () => setEditing(rule) },
                                        { label: t('common.delete'), icon: <IconTrash size={17} />, danger: true, onClick: () => void remove(rule) },
                                    ]}
                                />
                            </li>
                        ))}
                    </ol>
                </>
            )}
            <Sheet open={editing !== null} onClose={() => setEditing(null)} title={t(editing === 'new' ? 'rules.add' : 'rules.edit')}>
                {editing && <RuleForm rule={editing === 'new' ? undefined : editing} onDone={() => setEditing(null)} />}
            </Sheet>
        </Section>
    );
}

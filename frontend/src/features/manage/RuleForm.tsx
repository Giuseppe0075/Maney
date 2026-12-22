import { useState, type FormEvent } from 'react';
import { IconCheck, IconX } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { categoryRulesApi } from '../../api/categoryRules';
import { errorCode } from '../../api/client';
import { useCategories } from '../../data/queries';
import { useSubmit } from '../../data/useSubmit';
import { useApiError } from '../../data/useApiError';
import { RULE_MATCHES, type CategoryRule, type RuleMatch } from '../../types/bankImport';
import { testRule } from '../../utils/bankReview';
import { categoryOptions } from '../../utils/categories';
import { Button } from '../../ui/Button';
import { ComboField, SelectField, TextArea, TextField } from '../../ui/Field';
import { Segmented } from '../../ui/Segmented';
import { Note } from '../../ui/States';
import { toast } from '../../ui/toast';

const KINDS = ['ANY', 'EXPENSE', 'INCOME'] as const;
type RuleKind = (typeof KINDS)[number];
const MAX_PRIORITY = 1000;

/** Problems about the pattern, shown on its field. */
const PATTERN_ERRORS = new Set(['RULE_INVALID_REGEX', 'RULE_BACKREFERENCE', 'RULE_DUPLICATE']);

export function RuleForm({ rule, onDone }: { rule?: CategoryRule; onDone: () => void }) {
    const { t } = useTranslation();
    const showError = useApiError();
    const form = useSubmit();
    const { data: categories } = useCategories();
    const [pattern, setPattern] = useState(rule?.pattern ?? '');
    const [match, setMatch] = useState<RuleMatch>(rule?.match ?? 'CONTAINS');
    const [categoryId, setCategoryId] = useState<string | null>(rule ? String(rule.categoryId) : null);
    const [kind, setKind] = useState<RuleKind>(rule?.kind ?? 'ANY');
    const [priority, setPriority] = useState(String(rule?.priority ?? 0));
    const [samples, setSamples] = useState('');

    const lines = samples.split('\n').filter(line => line.trim() !== '');
    const probe = match === 'REGEX' && pattern.trim() ? testRule(pattern, match, '') : null;
    const regexError = probe && !probe.ok ? (probe.error === 'backReference' ? t('rules.backReference') : t('rules.invalidRegex', { detail: probe.detail ?? '' })) : undefined;

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        const value = Number(priority);
        const done = await form.submit(
            {
                pattern: pattern.trim() ? undefined : t('ui.required'),
                categoryId: categoryId ? undefined : t('ui.required'),
                priority: Number.isInteger(value) && Math.abs(value) <= MAX_PRIORITY ? undefined : t('rules.priorityHint'),
            },
            ['pattern', 'categoryId', 'priority'],
            () => {
                const body = { pattern: pattern.trim(), match, categoryId: Number(categoryId), kind: kind === 'ANY' ? null : kind, priority: value };
                return rule ? categoryRulesApi.update(rule.id, body) : categoryRulesApi.create(body);
            },
            err => (PATTERN_ERRORS.has(errorCode(err) ?? '') ? { pattern: showError(err) ?? undefined } : null),
        );
        if (!done) return;
        toast({ message: t('rules.saved', { pattern: pattern.trim() }) });
        onDone();
    };

    return (
        <form onSubmit={submit} noValidate className="grid gap-5">
            <Segmented full label={t('rules.matchLabel')} value={match} onChange={setMatch} options={RULE_MATCHES.map(value => ({ value, label: t(`rules.match.${value}`) }))} />
            <TextField label={t('rules.pattern')} hint={t(`rules.matchHint.${match}`)} value={pattern} maxLength={255} autoComplete="off" spellCheck={false} autoFocus={!rule} error={form.fields.pattern ?? regexError} onChange={value => (setPattern(value), form.clear('pattern'))} />
            <ComboField placeholder={t('ui.choose')} label={t('rules.category')} options={categoryOptions(categories ?? null)} value={categoryId} error={form.fields.categoryId} onChange={value => (setCategoryId(value), form.clear('categoryId'))} />
            <div className="grid grid-cols-[1fr_8rem] items-start gap-4">
                <SelectField label={t('rules.kind')} value={kind} onChange={value => setKind(value as RuleKind)} options={KINDS.map(value => ({ value, label: t(`rules.kinds.${value}`) }))} />
                <TextField label={t('rules.priority')} type="number" min={-MAX_PRIORITY} max={MAX_PRIORITY} step={1} value={priority} error={form.fields.priority} onChange={value => (setPriority(value), form.clear('priority'))} />
            </div>
            <p className="-mt-3 text-sm text-ink-2">{t('rules.priorityHint')}</p>
            <div className="rounded-3xl bg-fill p-4">
                <TextArea className="[&_textarea]:bg-bg" label={t('rules.test.title')} placeholder={t('rules.test.placeholder')} rows={3} value={samples} onChange={setSamples} />
                {pattern.trim() && lines.length > 0 && (
                    <ul role="status" className="mt-3 grid gap-1.5 text-sm">
                        {lines.map((line, i) => {
                            const result = testRule(pattern, match, line);
                            const hit = result.ok && result.matches;
                            return (
                                <li key={i} className="flex items-center gap-2">
                                    {hit ? <IconCheck size={16} className="shrink-0 text-up" /> : <IconX size={16} className="shrink-0 text-ink-2" />}
                                    <span className="min-w-0 flex-1 truncate">{line}</span>
                                    <span className="shrink-0 text-ink-2">{t(result.ok ? (hit ? 'rules.test.matches' : 'rules.test.noMatch') : 'rules.test.invalid')}</span>
                                </li>
                            );
                        })}
                    </ul>
                )}
                {match === 'REGEX' && <p className="mt-2 text-xs text-ink-2">{t('rules.test.regexNote')}</p>}
            </div>
            {form.error && <Note kind="error">{form.error}</Note>}
            <Button type="submit" variant="solid" size="lg" busy={form.busy}>
                {t('common.save')}
            </Button>
        </form>
    );
}

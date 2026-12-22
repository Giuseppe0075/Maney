import { useId, useState, type ComponentProps, type ReactNode } from 'react';
import { Select as BaseSelect } from '@base-ui/react/select';
import { Combobox } from '@base-ui/react/combobox';
import { Switch as BaseSwitch } from '@base-ui/react/switch';
import { IconCheck, IconChevronDown, IconSelector, IconX } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { cx } from './cx';

const CONTROL =
    'h-12 w-full min-w-0 rounded-2xl border border-transparent bg-fill px-4 text-base text-ink transition-colors placeholder:text-ink-2/80 hover:bg-fill-2 focus:bg-raised focus:border-ink focus:outline-none aria-invalid:border-down disabled:opacity-50';

interface Labelled {
    label: string;
    hint?: ReactNode;
    error?: string;
    /** The label is only read out, not shown. */
    quiet?: boolean;
    className?: string;
}

function Wrap({ id, label, hint, error, quiet, className, children }: Labelled & { id: string; children: ReactNode }) {
    return (
        <div className={cx('min-w-0', className)}>
            <label htmlFor={id} className={quiet ? 'sr-only' : 'mb-1.5 block text-sm font-semibold'}>
                {label}
            </label>
            {children}
            {error ? (
                <p id={`${id}-e`} className="mt-1.5 text-sm font-medium text-down">
                    {error}
                </p>
            ) : (
                hint && (
                    <p id={`${id}-h`} className="mt-1.5 text-[0.8125rem] text-ink-2">
                        {hint}
                    </p>
                )
            )}
        </div>
    );
}

const describedBy = (id: string, { error, hint }: Pick<Labelled, 'error' | 'hint'>) => (error ? `${id}-e` : hint ? `${id}-h` : undefined);

type TextFieldProps = Labelled & { value: string; onChange: (value: string) => void; suffix?: ReactNode } & Omit<
        ComponentProps<'input'>,
        'value' | 'onChange' | 'className'
    >;

/** Text, amounts (`inputMode="decimal"`) and dates (`type="date"`, the device's own picker). */
export function TextField({ label, hint, error, quiet, className, value, onChange, suffix, ...rest }: TextFieldProps) {
    const id = useId();
    return (
        <Wrap {...{ id, label, hint, error, quiet, className }}>
            <div className="relative">
                <input
                    id={id}
                    value={value}
                    onChange={event => onChange(event.currentTarget.value)}
                    aria-invalid={error ? true : undefined}
                    aria-describedby={describedBy(id, { error, hint })}
                    className={cx(CONTROL, suffix != null && 'pr-14')}
                    {...rest}
                />
                {suffix != null && <span className="pointer-events-none absolute inset-y-0 right-4 flex items-center text-sm font-semibold text-ink-2">{suffix}</span>}
            </div>
        </Wrap>
    );
}

export function TextArea({ label, hint, error, quiet, className, value, onChange, ...rest }: Labelled & { value: string; onChange: (value: string) => void } & Omit<ComponentProps<'textarea'>, 'value' | 'onChange' | 'className'>) {
    const id = useId();
    return (
        <Wrap {...{ id, label, hint, error, quiet, className }}>
            <textarea
                id={id}
                rows={3}
                value={value}
                onChange={event => onChange(event.currentTarget.value)}
                aria-invalid={error ? true : undefined}
                aria-describedby={describedBy(id, { error, hint })}
                className={cx(CONTROL, 'h-auto py-3')}
                {...rest}
            />
        </Wrap>
    );
}

export interface Option {
    value: string;
    label: string;
}

const ITEM = 'grid min-h-10 cursor-pointer grid-cols-[1fr_1rem] items-center gap-3 rounded-xl px-3 py-2 text-[0.9375rem] outline-none select-none data-highlighted:bg-fill';

interface SelectProps extends Labelled {
    value: string | null;
    onChange: (value: string) => void;
    options: readonly Option[];
    placeholder?: string;
    disabled?: boolean;
    /** Small pill for toolbars instead of a form control. */
    pill?: boolean;
}

/** One choice out of a short list. */
export function SelectField({ value, onChange, options, placeholder, disabled, pill, ...field }: SelectProps) {
    const id = useId();
    return (
        <Wrap id={id} {...field}>
            <BaseSelect.Root items={options as Option[]} value={value} onValueChange={next => next != null && onChange(next)} disabled={disabled}>
                <BaseSelect.Trigger
                    id={id}
                    aria-invalid={field.error ? true : undefined}
                    aria-describedby={describedBy(id, field)}
                    className={cx(
                        pill
                            ? 'inline-flex h-10 max-w-full items-center gap-1.5 rounded-full bg-fill pr-3 pl-4 text-sm font-semibold hover:bg-fill-2'
                            : cx(CONTROL, 'flex items-center justify-between gap-2 text-left data-popup-open:border-ink'),
                    )}
                >
                    <BaseSelect.Value className="truncate data-placeholder:text-ink-2" placeholder={placeholder} />
                    <IconSelector size={16} className="shrink-0 text-ink-2" />
                </BaseSelect.Trigger>
                <BaseSelect.Portal>
                    <BaseSelect.Positioner sideOffset={6} alignItemWithTrigger={false} className="z-75">
                        <BaseSelect.Popup className="pop min-w-(--anchor-width)">
                            <BaseSelect.List className="max-h-[min(22rem,var(--available-height))] max-w-[min(26rem,calc(100vw-2rem))] overflow-y-auto p-1.5">
                                {options.map(option => (
                                    <BaseSelect.Item key={option.value} value={option.value} className={ITEM}>
                                        <BaseSelect.ItemText>{option.label}</BaseSelect.ItemText>
                                        <BaseSelect.ItemIndicator>
                                            <IconCheck size={16} />
                                        </BaseSelect.ItemIndicator>
                                    </BaseSelect.Item>
                                ))}
                            </BaseSelect.List>
                        </BaseSelect.Popup>
                    </BaseSelect.Positioner>
                </BaseSelect.Portal>
            </BaseSelect.Root>
        </Wrap>
    );
}

interface ComboProps extends Omit<SelectProps, 'onChange' | 'pill'> {
    onChange: (value: string | null) => void;
    clearable?: boolean;
    /** Smaller, for rows of a list. */
    compact?: boolean;
}

/** One choice out of a long list, found by typing. */
export function ComboField({ value, onChange, options, placeholder, disabled, clearable, compact, ...field }: ComboProps) {
    const id = useId();
    const { t } = useTranslation();
    const selected = options.find(option => option.value === value) ?? null;
    return (
        <Wrap id={id} {...field}>
            <Combobox.Root
                items={options as Option[]}
                value={selected}
                onValueChange={(next: Option | null) => (next || clearable) && onChange(next?.value ?? null)}
                isItemEqualToValue={(a: Option, b: Option) => a.value === b.value}
                disabled={disabled}
            >
                <Combobox.InputGroup className="relative">
                    <Combobox.Input
                        id={id}
                        placeholder={placeholder}
                        aria-invalid={field.error ? true : undefined}
                        aria-describedby={describedBy(id, field)}
                        className={cx(CONTROL, 'truncate pr-11', compact && 'h-10 rounded-xl px-3 text-sm')}
                    />
                    <div className="absolute inset-y-0 right-2 flex items-center text-ink-2">
                        {clearable && selected ? (
                            <Combobox.Clear aria-label={t('common.clear')} className="grid size-8 place-items-center rounded-full hover:bg-fill-2">
                                <IconX size={15} />
                            </Combobox.Clear>
                        ) : (
                            <Combobox.Trigger aria-label={t('ui.openList')} className="grid size-8 place-items-center rounded-full">
                                <IconChevronDown size={16} />
                            </Combobox.Trigger>
                        )}
                    </div>
                </Combobox.InputGroup>
                <Combobox.Portal>
                    <Combobox.Positioner sideOffset={6} className="z-75">
                        <Combobox.Popup className="pop w-(--anchor-width) min-w-60">
                            <Combobox.Empty className="px-4 py-3 text-sm text-ink-2 empty:hidden">{t('ui.noMatch')}</Combobox.Empty>
                            <Combobox.List className="max-h-[min(20rem,var(--available-height))] overflow-y-auto p-1.5 data-empty:p-0">
                                {(option: Option) => (
                                    <Combobox.Item key={option.value} value={option} className={ITEM}>
                                        <span>{option.label}</span>
                                        <Combobox.ItemIndicator>
                                            <IconCheck size={16} />
                                        </Combobox.ItemIndicator>
                                    </Combobox.Item>
                                )}
                            </Combobox.List>
                        </Combobox.Popup>
                    </Combobox.Positioner>
                </Combobox.Portal>
            </Combobox.Root>
        </Wrap>
    );
}

/** Free words added with Enter or a comma; known ones are suggested. */
export function TagsField({ value, onChange, suggestions = [], placeholder, ...field }: Labelled & { value: string[]; onChange: (value: string[]) => void; suggestions?: string[]; placeholder?: string }) {
    const id = useId();
    const { t } = useTranslation();
    const [text, setText] = useState('');
    const add = (tag: string) => {
        const clean = tag.trim();
        if (clean && !value.includes(clean)) onChange([...value, clean]);
        setText('');
    };
    const offered = suggestions.filter(s => !value.includes(s) && (text === '' || s.toLowerCase().includes(text.toLowerCase()))).slice(0, 8);
    return (
        <Wrap id={id} {...field}>
            <div className="flex min-h-12 flex-wrap items-center gap-1.5 rounded-2xl border border-transparent bg-fill p-1.5 focus-within:border-ink focus-within:bg-raised">
                {value.map(tag => (
                    <span key={tag} className="inline-flex h-8 items-center gap-1 rounded-full bg-fill-2 pr-1 pl-3 text-sm font-medium">
                        {tag}
                        <button type="button" aria-label={t('ui.removeTag', { tag })} onClick={() => onChange(value.filter(v => v !== tag))} className="grid size-6 place-items-center rounded-full hover:bg-ink/10">
                            <IconX size={13} />
                        </button>
                    </span>
                ))}
                <input
                    id={id}
                    value={text}
                    placeholder={value.length === 0 ? placeholder : undefined}
                    onChange={event => setText(event.currentTarget.value)}
                    onKeyDown={event => {
                        if ((event.key === 'Enter' || event.key === ',') && text.trim()) {
                            event.preventDefault();
                            add(text);
                        } else if (event.key === 'Backspace' && text === '' && value.length > 0) onChange(value.slice(0, -1));
                    }}
                    onBlur={() => text.trim() && add(text)}
                    className="h-8 min-w-24 flex-1 bg-transparent px-2.5 text-base outline-none placeholder:text-ink-2/80"
                />
            </div>
            {offered.length > 0 && (
                <div className="mt-2 flex flex-wrap gap-1.5">
                    {offered.map(tag => (
                        <button key={tag} type="button" onMouseDown={event => event.preventDefault()} onClick={() => add(tag)} className="h-8 rounded-full border border-line px-3 text-sm hover:bg-fill">
                            {tag}
                        </button>
                    ))}
                </div>
            )}
        </Wrap>
    );
}

export function SwitchField({ label, hint, checked, onChange, disabled }: { label: string; hint?: ReactNode; checked: boolean; onChange: (checked: boolean) => void; disabled?: boolean }) {
    const id = useId();
    return (
        <div className="flex items-start justify-between gap-4 py-1">
            <label htmlFor={id} className="min-w-0">
                <span className="block text-[0.9375rem] font-semibold">{label}</span>
                {hint && <span className="mt-0.5 block text-[0.8125rem] text-ink-2">{hint}</span>}
            </label>
            <BaseSwitch.Root
                id={id}
                checked={checked}
                onCheckedChange={onChange}
                disabled={disabled}
                className="mt-0.5 flex h-7 w-12 shrink-0 cursor-pointer rounded-full bg-ink-2/45 p-0.75 transition-colors data-checked:bg-ink"
            >
                <BaseSwitch.Thumb className="size-5.5 rounded-full bg-bg transition-transform duration-200 data-checked:translate-x-5" />
            </BaseSwitch.Root>
        </div>
    );
}

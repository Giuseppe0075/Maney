import { useState, type ReactNode } from 'react';
import { Button, Chip, Group, Input, SimpleGrid, Stack, Text, UnstyledButton } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import type { Category } from '../../types/ledger';
import { indexCategories } from '../../utils/categories';

/** Top-level categories shown before "show all". */
const VISIBLE = 8;

interface Props {
    categories: Category[];
    /** How often each category id was used recently (a subcategory counts for its parent too). */
    usage: Record<number, number>;
    value: number | null;
    onChange: (id: number | null) => void;
    error?: string;
    /** Replaces the "Category" label; null hides it (the caller shows its own). */
    label?: ReactNode;
}

const byUsage = (usage: Record<number, number>) => (a: Category, b: Category) => (usage[b.id] ?? 0) - (usage[a.id] ?? 0);

/**
 * A grid of top-level categories with their emoji, most used first; picking one with subcategories shows them below.
 * Picking the selected category again clears the choice (the category is optional).
 */
export function CategoryPicker({ categories, usage, value, onChange, error, label }: Props) {
    const { t } = useTranslation();
    const [showAll, setShowAll] = useState(false);
    const info = value == null ? undefined : indexCategories(categories).get(value);
    const selectedTop = info ? (info.parent ?? info.category) : null;

    // Array.sort is stable: equally used categories keep the API's alphabetical order.
    const ordered = [...categories].sort(byUsage(usage));
    let visible = showAll ? ordered : ordered.slice(0, VISIBLE);
    if (selectedTop && !visible.some(c => c.id === selectedTop.id)) visible = [...visible, selectedTop];

    return (
        <Input.Wrapper label={label === undefined ? t('quickAdd.category') : label} error={error}>
            <Stack gap="xs" mt={label === null ? 0 : 4}>
                <SimpleGrid cols={{ base: 4, xs: 5 }} spacing={6} verticalSpacing={6}>
                    {visible.map(category => {
                        const selected = selectedTop?.id === category.id;
                        return (
                            <UnstyledButton
                                key={category.id}
                                type="button"
                                aria-pressed={selected}
                                title={category.name}
                                onClick={() => onChange(selected && value === category.id ? null : category.id)}
                                p={6}
                                style={{
                                    borderRadius: 'var(--mantine-radius-md)',
                                    border: `1px solid ${selected ? 'var(--mantine-primary-color-filled)' : 'var(--mantine-color-default-border)'}`,
                                    background: selected ? 'var(--mantine-primary-color-light)' : undefined,
                                    textAlign: 'center',
                                }}
                            >
                                <Text fz={22} lh={1.2} aria-hidden>
                                    {category.emoji ?? '🏷️'}
                                </Text>
                                <Text size="xs" lineClamp={1} fw={selected ? 700 : 400}>
                                    {category.name}
                                </Text>
                            </UnstyledButton>
                        );
                    })}
                </SimpleGrid>
                {ordered.length > VISIBLE && (
                    <Button variant="subtle" size="compact-sm" onClick={() => setShowAll(s => !s)} style={{ alignSelf: 'flex-start' }}>
                        {showAll ? t('quickAdd.fewerCategories') : t('quickAdd.allCategories', { count: ordered.length })}
                    </Button>
                )}
                {selectedTop && selectedTop.children.length > 0 && (
                    <Chip.Group
                        value={String(value)}
                        onChange={next => onChange(Number(next))}
                    >
                        <Group gap={6} aria-label={t('quickAdd.subcategories', { name: selectedTop.name })} role="group">
                            <Chip value={String(selectedTop.id)} size="sm" variant="outline">
                                {t('quickAdd.wholeCategory', { name: selectedTop.name })}
                            </Chip>
                            {[...selectedTop.children].sort(byUsage(usage)).map(child => (
                                <Chip key={child.id} value={String(child.id)} size="sm" variant="outline">
                                    {child.emoji ? `${child.emoji} ${child.name}` : child.name}
                                </Chip>
                            ))}
                        </Group>
                    </Chip.Group>
                )}
            </Stack>
        </Input.Wrapper>
    );
}

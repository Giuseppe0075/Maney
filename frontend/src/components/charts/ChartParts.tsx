import type { ReactNode } from 'react';
// Only the pages with charts need these styles; importing them here keeps them out of the first load.
import '@mantine/charts/styles.css';
import { Box, Group, Paper, Stack, Text } from '@mantine/core';

/**
 * The key of a series next to its name: a short stroke for lines, a small square for areas and bars. Identity never
 * rides on text colour: labels stay in the normal text colour.
 */
export function SeriesKey({ color, kind = 'box' }: { color: string; kind?: 'box' | 'line' }) {
    return kind === 'line' ? (
        <Box component="span" aria-hidden w={14} h={2} bg={color} style={{ display: 'inline-block', borderRadius: 1, flexShrink: 0 }} />
    ) : (
        <Box component="span" aria-hidden w={10} h={10} bg={color} style={{ display: 'inline-block', borderRadius: 2, flexShrink: 0 }} />
    );
}

export interface TooltipRow {
    key: string;
    color?: string;
    kind?: 'box' | 'line';
    label: string;
    value: string;
    strong?: boolean;
}

/** Hover readout of a chart: every series at that point, value first. */
export function ChartTooltipCard({ title, rows, note }: { title: string; rows: TooltipRow[]; note?: ReactNode }) {
    return (
        <Paper withBorder shadow="md" p="xs" radius="md" miw={180}>
            <Text size="xs" fw={600} mb={4}>
                {title}
            </Text>
            <Stack gap={2}>
                {rows.map(row => (
                    <Group key={row.key} gap={8} wrap="nowrap" justify="space-between">
                        <Group gap={6} wrap="nowrap">
                            {row.color ? <SeriesKey color={row.color} kind={row.kind} /> : <Box w={14} />}
                            <Text size="xs" c="dimmed">
                                {row.label}
                            </Text>
                        </Group>
                        <Text size="xs" fw={row.strong ? 700 : 600} style={{ fontVariantNumeric: 'tabular-nums' }}>
                            {row.value}
                        </Text>
                    </Group>
                ))}
            </Stack>
            {note && (
                <Text size="xs" c="dimmed" mt={4} maw={240}>
                    {note}
                </Text>
            )}
        </Paper>
    );
}

export interface BarPart {
    key: string;
    color: string;
    value: number;
}

/**
 * One whole split into parts, as a thin bar without text: the list next to it carries the names and figures. Parts
 * at zero or below draw nothing; a 2 px gap separates neighbours.
 */
export function SegmentedBar({ parts, label }: { parts: BarPart[]; label: string }) {
    const visible = parts.filter(p => p.value > 0);
    const sum = visible.reduce((total, p) => total + p.value, 0);
    if (sum <= 0) return null;
    return (
        <Box role="img" aria-label={label} style={{ display: 'flex', gap: 2, height: 8 }}>
            {visible.map(part => (
                <Box
                    key={part.key}
                    bg={part.color}
                    style={{ flexGrow: part.value / sum, flexBasis: 0, minWidth: 2, borderRadius: 4 }}
                />
            ))}
        </Box>
    );
}

/** A ranked bar for a meter list: its length is the share of the largest value in the list. */
export function MeterBar({ value, max, color }: { value: number; max: number; color: string }) {
    const pct = max > 0 ? Math.max(0, Math.min(1, value / max)) * 100 : 0;
    return (
        <Box aria-hidden h={8} style={{ borderRadius: 4, background: 'var(--mantine-color-default-hover)' }}>
            <Box h={8} bg={color} style={{ width: `${pct}%`, borderRadius: 4, minWidth: pct > 0 ? 2 : 0 }} />
        </Box>
    );
}

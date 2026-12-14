import { useId, type CSSProperties, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { Anchor, Box, Card, Group, Text, Title } from '@mantine/core';
import { useElementSize } from '@mantine/hooks';
import { useSectionChrome } from '../context/sectionChrome';
import { SeriesKey } from './charts/ChartParts';

/** How the title reads: a section heading, the big figure's caption, or a tile's small uppercase label. */
export type SectionVariant = 'section' | 'headline' | 'tile';

interface SectionCardProps {
    title: string;
    /** Heading level on normal pages; on the dashboard every widget is a level-2 section. */
    titleOrder?: 2 | 3;
    variant?: SectionVariant;
    /** A colour key before a tile's label. */
    marker?: string;
    /** Controls in the header, after the title (a range or dimension picker). */
    actions?: ReactNode;
    /** A "details" link at the end of the header. */
    link?: { to: string; label: string };
    /** A line under the header. */
    subtitle?: ReactNode;
    h?: CSSProperties['height'];
    children: ReactNode;
}

const FILL_CARD: CSSProperties = { height: '100%', display: 'flex', flexDirection: 'column' };
const FILL_BODY: CSSProperties = { flex: 1, minHeight: 0, overflow: 'auto', display: 'flex', flexDirection: 'column' };

/**
 * The card every dashboard block and analysis section renders: title, header controls, optional link, body. On a
 * normal page it is a plain card. Inside a dashboard widget (see `context/sectionChrome`) the header also carries the
 * edit controls and, in a grid cell, the card fills the cell and its body scrolls. Content that should take the
 * remaining height (charts) goes in a {@link ChartArea}; wrappers between it and the body can add `flex: 1` and
 * `minHeight: 0`, which do nothing on a normal page.
 */
export function SectionCard({ title, titleOrder = 2, variant = 'section', marker, actions, link, subtitle, h, children }: SectionCardProps) {
    const chrome = useSectionChrome();
    const titleId = useId();
    const fill = chrome?.fill ?? false;
    const tile = variant === 'tile';

    const heading =
        variant === 'section' ? (
            <Title order={chrome ? 2 : titleOrder} size="h4" id={titleId}>
                {title}
            </Title>
        ) : (
            <Group gap={6} wrap="nowrap" miw={0}>
                {marker && <SeriesKey color={marker} />}
                <Text
                    component="h2"
                    id={titleId}
                    m={0}
                    size={tile ? 'xs' : 'sm'}
                    c="dimmed"
                    fw={600}
                    tt={tile ? 'uppercase' : undefined}
                    truncate
                >
                    {title}
                </Text>
            </Group>
        );
    const linkNode = link && (
        <Anchor component={Link} to={link.to} size="sm">
            {link.label}
        </Anchor>
    );
    // A tile's header is one small line: its edit controls overlap the padding instead of making the tile taller.
    const controlMargin = tile ? { margin: '-6px 0' } : undefined;
    const end = actions || linkNode ? (
        <Group gap="xs" wrap="nowrap">
            {actions}
            {linkNode}
        </Group>
    ) : null;
    const headerGap = variant === 'section' ? (subtitle ? 4 : 'sm') : 0;
    const header = (
        <Group
            justify="space-between"
            mb={chrome?.controls ? 0 : headerGap}
            wrap={tile ? 'nowrap' : 'wrap'}
            gap="xs"
            style={chrome?.controls ? { flex: 1, minWidth: 0 } : fill ? { flex: 'none' } : undefined}
        >
            <Group gap={6} wrap="nowrap" miw={0}>
                {chrome?.controls && (
                    <Group gap={4} wrap="nowrap" style={controlMargin}>
                        {chrome.controls.start}
                    </Group>
                )}
                {heading}
            </Group>
            {end}
        </Group>
    );

    return (
        <Card
            withBorder
            component="section"
            aria-labelledby={titleId}
            h={h}
            p={tile ? 'sm' : undefined}
            radius={tile ? 'md' : undefined}
            style={fill ? FILL_CARD : undefined}
        >
            {chrome?.controls ? (
                // The edit controls stay on the first line when the title and its actions wrap.
                <Group justify="space-between" align="flex-start" wrap="nowrap" gap="xs" mb={headerGap} style={{ flex: 'none' }}>
                    {header}
                    <Group gap={4} wrap="nowrap" style={controlMargin}>
                        {chrome.controls.end}
                    </Group>
                </Group>
            ) : (
                header
            )}
            {subtitle && (
                <Box mb="sm" style={fill ? { flex: 'none' } : undefined}>
                    {subtitle}
                </Box>
            )}
            {fill ? <Box style={FILL_BODY}>{children}</Box> : children}
        </Card>
    );
}

/** The smallest a chart gets in a short widget; below it the widget's body scrolls. */
const MIN_FILL_HEIGHT = 140;

/**
 * Gives a chart its height: `height` on a normal page and in the phone stack, the remaining height of the widget in a
 * grid cell (measured, so the chart redraws when the widget is resized).
 */
export function ChartArea({ height, children }: { height: number; children: (height: number) => ReactNode }) {
    const chrome = useSectionChrome();
    const { ref, height: measured } = useElementSize();
    if (!chrome?.fill) return <>{children(height)}</>;
    return (
        <Box ref={ref} style={{ flex: 1, minHeight: MIN_FILL_HEIGHT, overflow: 'hidden' }}>
            {measured > 0 && children(Math.floor(measured))}
        </Box>
    );
}

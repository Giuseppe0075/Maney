import { Box, Stack, Text } from '@mantine/core';
import { Responsive, useContainerWidth, type Layout } from 'react-grid-layout';
import 'react-grid-layout/css/styles.css';
import { useTranslation } from 'react-i18next';
import type { DashboardLayout, WidgetInstance } from '../../types/dashboard';
import {
    breakpointOf,
    changeSetting,
    GRID_BREAKPOINTS,
    GRID_COLS,
    gridItems,
    mergeEdited,
    moveInStack,
    removeWidget,
    sameItems,
    stackOrder,
} from '../../utils/dashboardLayout';
import { REGISTRY } from './registry';
import { WidgetFrame } from './WidgetFrame';
import classes from './dashboard.module.css';

const ROW_HEIGHT = 40;
const MARGIN = [16, 16] as const;
const NO_PADDING = [0, 0] as const;

interface DashboardGridProps {
    layout: DashboardLayout;
    editing: boolean;
    /** Called in edit mode only, with the layout after a drag, a resize, a move, a removal or a settings change. */
    onChange: (layout: DashboardLayout) => void;
}

/**
 * The widgets: a draggable, resizable grid on a wide container (lg 12 columns, sm 6), a plain stack at natural
 * height on a narrow one (a phone). Breakpoints follow the container's width, not the window's. Only a drag or a
 * resize the user finishes (or a ↑/↓ on the stack) stores the breakpoint it happened on; the grid's own compaction
 * (on mount, or after a change of width) is never taken as an edit.
 */
export function DashboardGrid({ layout, editing, onChange }: DashboardGridProps) {
    const { t } = useTranslation();
    const { width, containerRef, mounted } = useContainerWidth({ measureBeforeMount: true });
    const breakpoint = breakpointOf(width);

    const frame = (widget: WidgetInstance, fill: boolean, onMove?: { up?: () => void; down?: () => void }) => (
        <WidgetFrame
            widget={widget}
            editing={editing}
            fill={fill}
            onRemove={() => onChange(removeWidget(layout, widget.id))}
            onSetting={(key, value) => onChange(changeSetting(layout, widget.id, key, value))}
            onMove={onMove}
        />
    );

    let content = null;
    if (mounted && layout.widgets.length === 0) {
        content = (
            <Text c="dimmed" ta="center" py="xl">
                {t('dashboard.edit.empty')}
            </Text>
        );
    } else if (mounted && breakpoint === 'xs') {
        const byId = new Map(layout.widgets.map(w => [w.id, w]));
        const order = stackOrder(layout);
        content = (
            <Stack gap="md">
                {order.map((id, index) => {
                    const widget = byId.get(id);
                    if (!widget) return null;
                    const move = (delta: -1 | 1) => () => onChange(moveInStack(layout, id, delta));
                    return (
                        <Box key={id}>
                            {frame(widget, false, {
                                up: index > 0 ? move(-1) : undefined,
                                down: index < order.length - 1 ? move(1) : undefined,
                            })}
                        </Box>
                    );
                })}
            </Stack>
        );
    } else if (mounted) {
        const gridBreakpoint = breakpoint === 'lg' ? 'lg' : 'sm';
        const lg = gridItems(layout, 'lg', REGISTRY);
        const sm = gridItems(layout, 'sm', REGISTRY);
        const shown = gridBreakpoint === 'lg' ? lg : sm;
        const byId = new Map(layout.widgets.map(w => [w.id, w]));
        const stop = (next: Layout) => {
            if (editing && !sameItems(next, shown)) onChange(mergeEdited(layout, gridBreakpoint, next));
        };
        content = (
            <Responsive
                width={width}
                breakpoint={gridBreakpoint}
                breakpoints={GRID_BREAKPOINTS}
                cols={GRID_COLS}
                layouts={{ lg, sm }}
                rowHeight={ROW_HEIGHT}
                margin={MARGIN}
                containerPadding={NO_PADDING}
                dragConfig={{ enabled: editing, handle: '.widget-handle' }}
                resizeConfig={{ enabled: editing }}
                onDragStop={stop}
                onResizeStop={stop}
                className={editing ? `${classes.grid} ${classes.editing}` : classes.grid}
            >
                {shown.map(item => {
                    const widget = byId.get(item.i);
                    return widget ? <div key={item.i}>{frame(widget, true)}</div> : null;
                })}
            </Responsive>
        );
    }

    return (
        <div ref={containerRef}>
            {editing && mounted && (
                <Text size="sm" c="dimmed" mb="sm">
                    {breakpoint === 'xs' ? t('dashboard.edit.hintStack') : t('dashboard.edit.hint')}
                </Text>
            )}
            {content}
        </div>
    );
}

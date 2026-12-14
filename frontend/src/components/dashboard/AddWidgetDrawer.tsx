import { Button, Drawer, Group, Paper, Stack, Text } from '@mantine/core';
import { useMediaQuery } from '@mantine/hooks';
import { IconPlus } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import type { DashboardLayout, WidgetType } from '../../types/dashboard';
import { canAdd, MAX_WIDGETS } from '../../utils/dashboardLayout';
import { REGISTRY, WIDGET_ORDER } from './registry';

interface AddWidgetDrawerProps {
    opened: boolean;
    onClose: () => void;
    layout: DashboardLayout;
    onAdd: (type: WidgetType) => void;
}

/** The catalog: every widget with its description and an Add button; a single widget already on the page is disabled. */
export function AddWidgetDrawer({ opened, onClose, layout, onAdd }: AddWidgetDrawerProps) {
    const { t } = useTranslation();
    const isMobile = useMediaQuery('(max-width: 48em)');
    const full = layout.widgets.length >= MAX_WIDGETS;
    return (
        <Drawer
            opened={opened}
            onClose={onClose}
            title={t('dashboard.catalog.title')}
            position={isMobile ? 'bottom' : 'right'}
            size={isMobile ? '85%' : 'md'}
        >
            <Stack gap="sm">
                {full && (
                    <Text size="sm" c="orange">
                        {t('dashboard.catalog.limit', { count: MAX_WIDGETS })}
                    </Text>
                )}
                {WIDGET_ORDER.map(type => {
                    const title = t(`dashboard.widgets.${type}.title`);
                    const present = REGISTRY[type].single && layout.widgets.some(w => w.type === type);
                    return (
                        <Paper key={type} withBorder p="sm" radius="md">
                            <Group justify="space-between" wrap="nowrap" gap="sm" align="center">
                                <div style={{ minWidth: 0 }}>
                                    <Text fw={600} size="sm">
                                        {title}
                                    </Text>
                                    <Text size="xs" c="dimmed">
                                        {t(`dashboard.widgets.${type}.description`)}
                                    </Text>
                                </div>
                                <Button
                                    size="compact-sm"
                                    variant="light"
                                    leftSection={present ? undefined : <IconPlus size={14} />}
                                    disabled={!canAdd(layout, type, REGISTRY)}
                                    onClick={() => onAdd(type)}
                                    aria-label={present ? undefined : t('dashboard.catalog.addAria', { name: title })}
                                    style={{ flexShrink: 0 }}
                                >
                                    {present ? t('dashboard.catalog.present') : t('dashboard.catalog.add')}
                                </Button>
                            </Group>
                        </Paper>
                    );
                })}
            </Stack>
        </Drawer>
    );
}

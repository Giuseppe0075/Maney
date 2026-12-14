import type { ReactNode } from 'react';
import { ActionIcon, Menu } from '@mantine/core';
import { IconArrowDown, IconArrowUp, IconCheck, IconGripVertical, IconSettings, IconX } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { SectionChromeContext, type SectionChrome } from '../../context/sectionChrome';
import type { WidgetInstance } from '../../types/dashboard';
import { REGISTRY, widgetTitle } from './registry';
import classes from './dashboard.module.css';

interface WidgetFrameProps {
    widget: WidgetInstance;
    editing: boolean;
    /** In a grid cell (lg/sm): fill it. In the phone stack: natural height, with ↑/↓ instead of the drag handle. */
    fill: boolean;
    onRemove: () => void;
    onSetting: (key: string, value: string) => void;
    /** Phone stack only; a missing direction is disabled (first or last widget). */
    onMove?: { up?: () => void; down?: () => void };
}

/**
 * Renders a widget and, through the section chrome, tells its SectionCard to fill the cell and to carry the edit
 * controls: the drag handle (or ↑/↓ on a phone), the settings menu and remove.
 */
export function WidgetFrame({ widget, editing, fill, onRemove, onSetting, onMove }: WidgetFrameProps) {
    const { t } = useTranslation();
    const definition = REGISTRY[widget.type];
    const name = widgetTitle(t, widget);
    const settings = widget.settings ?? {};

    let controls: SectionChrome['controls'] = null;
    if (editing) {
        const start: ReactNode = onMove ? (
            <>
                <ActionIcon variant="default" size="md" onClick={onMove.up} disabled={!onMove.up} aria-label={t('dashboard.edit.moveUp', { name })}>
                    <IconArrowUp size={16} />
                </ActionIcon>
                <ActionIcon variant="default" size="md" onClick={onMove.down} disabled={!onMove.down} aria-label={t('dashboard.edit.moveDown', { name })}>
                    <IconArrowDown size={16} />
                </ActionIcon>
            </>
        ) : (
            <ActionIcon
                component="span"
                variant="subtle"
                color="gray"
                size="md"
                className={`${classes.handle} widget-handle`}
                aria-label={t('dashboard.edit.drag', { name })}
                title={t('dashboard.edit.drag', { name })}
            >
                <IconGripVertical size={18} />
            </ActionIcon>
        );
        const end: ReactNode = (
            <>
                {definition.settings && (
                    <Menu position="bottom-end" withinPortal>
                        <Menu.Target>
                            <ActionIcon variant="subtle" color="gray" size="md" aria-label={t('dashboard.edit.settings', { name })}>
                                <IconSettings size={18} />
                            </ActionIcon>
                        </Menu.Target>
                        <Menu.Dropdown>
                            {definition.settings.map(setting => (
                                <div key={setting.key}>
                                    <Menu.Label>{setting.label(t)}</Menu.Label>
                                    {setting.options.map(option => {
                                        const selected = (settings[setting.key] ?? setting.options[0]) === option;
                                        return (
                                            <Menu.Item
                                                key={option}
                                                onClick={() => onSetting(setting.key, option)}
                                                leftSection={<IconCheck size={14} style={{ visibility: selected ? 'visible' : 'hidden' }} />}
                                                aria-checked={selected}
                                                role="menuitemradio"
                                            >
                                                {setting.optionLabel(t, option)}
                                            </Menu.Item>
                                        );
                                    })}
                                </div>
                            ))}
                        </Menu.Dropdown>
                    </Menu>
                )}
                <ActionIcon variant="subtle" color="red" size="md" onClick={onRemove} aria-label={t('dashboard.edit.remove', { name })}>
                    <IconX size={18} />
                </ActionIcon>
            </>
        );
        controls = { start, end };
    }

    const { Widget } = definition;
    return (
        <SectionChromeContext.Provider value={{ fill, controls }}>
            <Widget settings={settings} />
        </SectionChromeContext.Provider>
    );
}

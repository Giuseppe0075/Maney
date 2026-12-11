import { ActionIcon, Group, Menu, Tooltip, useComputedColorScheme, useMantineColorScheme } from '@mantine/core';
import { IconCheck, IconLanguage, IconMoon, IconSun } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { LANGUAGES } from '../../i18n';

export function LanguageMenu() {
    const { t, i18n } = useTranslation();
    return (
        <Menu position="bottom-end" withinPortal>
            <Menu.Target>
                <Tooltip label={t('language.label')}>
                    <ActionIcon variant="subtle" color="gray" size="lg" aria-label={t('language.label')}>
                        <IconLanguage size={20} />
                    </ActionIcon>
                </Tooltip>
            </Menu.Target>
            <Menu.Dropdown>
                {LANGUAGES.map(language => (
                    <Menu.Item
                        key={language}
                        onClick={() => void i18n.changeLanguage(language)}
                        rightSection={i18n.resolvedLanguage === language ? <IconCheck size={14} /> : null}
                        lang={language}
                    >
                        {t(`language.${language}`)}
                    </Menu.Item>
                ))}
            </Menu.Dropdown>
        </Menu>
    );
}

/** Switches between light and dark; "follow the system" is in the settings. */
export function ThemeToggle() {
    const { t } = useTranslation();
    const { setColorScheme } = useMantineColorScheme();
    const computed = useComputedColorScheme('light', { getInitialValueInEffect: false });
    const next = computed === 'dark' ? 'light' : 'dark';
    const label = next === 'dark' ? t('theme.toDark') : t('theme.toLight');
    return (
        <Tooltip label={label}>
            <ActionIcon variant="subtle" color="gray" size="lg" aria-label={label} onClick={() => setColorScheme(next)}>
                {computed === 'dark' ? <IconSun size={20} /> : <IconMoon size={20} />}
            </ActionIcon>
        </Tooltip>
    );
}

export function HeaderControls() {
    return (
        <Group gap={4} wrap="nowrap">
            <LanguageMenu />
            <ThemeToggle />
        </Group>
    );
}

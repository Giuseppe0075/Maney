import { ActionIcon, Group, Menu, Tooltip, useComputedColorScheme, useMantineColorScheme } from '@mantine/core';
import { IconCheck, IconEye, IconEyeOff, IconLanguage, IconMoon, IconSun } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { LANGUAGES } from '../../i18n';
import { setAmountsHidden, useAmountsHidden } from '../../utils/hideAmounts';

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

/** Hides every amount, to show the app to someone without showing them the figures. */
export function HideAmountsToggle() {
    const { t } = useTranslation();
    const hidden = useAmountsHidden();
    const label = hidden ? t('hideAmounts.show') : t('hideAmounts.hide');
    return (
        <Tooltip label={label}>
            <ActionIcon
                variant={hidden ? 'light' : 'subtle'}
                color={hidden ? undefined : 'gray'}
                size="lg"
                aria-label={label}
                aria-pressed={hidden}
                onClick={() => setAmountsHidden(!hidden)}
            >
                {hidden ? <IconEyeOff size={20} /> : <IconEye size={20} />}
            </ActionIcon>
        </Tooltip>
    );
}

/** The header's buttons; `hideAmounts` only where there are amounts to hide (not on the login pages). */
export function HeaderControls({ hideAmounts = false }: { hideAmounts?: boolean }) {
    return (
        <Group gap={4} wrap="nowrap">
            {hideAmounts && <HideAmountsToggle />}
            <LanguageMenu />
            <ThemeToggle />
        </Group>
    );
}

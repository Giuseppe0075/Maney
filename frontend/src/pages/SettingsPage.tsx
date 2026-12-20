import { Button, Card, Group, SegmentedControl, Stack, Text, Title, useMantineColorScheme, type MantineColorScheme } from '@mantine/core';
import { IconLogout } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { DeleteDataCard } from '../components/DeleteDataCard';
import { DemoResetCard } from '../components/DemoResetCard';
import { PageHeader } from '../components/states';
import { useAuth } from '../context/auth';
import { LANGUAGES, type Language } from '../i18n';

export function SettingsPage() {
    const { t, i18n } = useTranslation();
    const { user, logout } = useAuth();
    const { colorScheme, setColorScheme } = useMantineColorScheme();

    return (
        <>
            <PageHeader title={t('settings.title')} />
            <Stack gap="md" maw={560}>
                <Card withBorder>
                    <Title order={2} size="h4" mb="xs">
                        {t('settings.account')}
                    </Title>
                    <Stack gap={4}>
                        <Group gap="xs">
                            <Text c="dimmed" size="sm" w={110}>
                                {t('auth.username')}
                            </Text>
                            <Text>{user.username}</Text>
                        </Group>
                        <Group gap="xs">
                            <Text c="dimmed" size="sm" w={110}>
                                {t('auth.email')}
                            </Text>
                            <Text style={{ wordBreak: 'break-all' }}>{user.email}</Text>
                        </Group>
                    </Stack>
                </Card>

                <Card withBorder>
                    <Stack gap="md">
                        <Stack gap={6}>
                            <Text fw={600} id="language-label">
                                {t('settings.language')}
                            </Text>
                            <SegmentedControl
                                aria-labelledby="language-label"
                                value={i18n.resolvedLanguage ?? 'it'}
                                onChange={value => void i18n.changeLanguage(value as Language)}
                                data={LANGUAGES.map(language => ({ value: language, label: t(`language.${language}`) }))}
                            />
                        </Stack>
                        <Stack gap={6}>
                            <Text fw={600} id="theme-label">
                                {t('settings.theme')}
                            </Text>
                            <SegmentedControl
                                aria-labelledby="theme-label"
                                value={colorScheme}
                                onChange={value => setColorScheme(value as MantineColorScheme)}
                                data={[
                                    { value: 'auto', label: t('theme.auto') },
                                    { value: 'light', label: t('theme.light') },
                                    { value: 'dark', label: t('theme.dark') },
                                ]}
                            />
                        </Stack>
                    </Stack>
                </Card>

                <Button
                    variant="light"
                    color="red"
                    leftSection={<IconLogout size={18} />}
                    onClick={() => void logout()}
                    style={{ alignSelf: 'flex-start' }}
                >
                    {t('nav.logout')}
                </Button>

                {user.demo && <DemoResetCard />}
                <DeleteDataCard />
            </Stack>
        </>
    );
}

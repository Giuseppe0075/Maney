import { Link } from 'react-router-dom';
import { Card, NavLink, Stack } from '@mantine/core';
import { IconChevronRight, IconLogout } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { MORE_ITEMS } from '../components/layout/nav';
import { PageHeader } from '../components/states';
import { useAuth } from '../context/auth';

/** "Altro" on mobile: the pages that don't fit in the tab bar. */
export function MorePage() {
    const { t } = useTranslation();
    const { logout } = useAuth();
    return (
        <>
            <PageHeader title={t('nav.more')} />
            <Card withBorder p={0}>
                <Stack gap={0}>
                    {MORE_ITEMS.map(item => (
                        <NavLink
                            key={item.key}
                            component={Link}
                            to={item.path}
                            label={t(`nav.${item.key}`)}
                            description={t(`more.${item.key}`)}
                            leftSection={<item.icon size={22} stroke={1.6} />}
                            rightSection={<IconChevronRight size={16} />}
                            py="md"
                        />
                    ))}
                    <NavLink
                        component="button"
                        label={t('nav.logout')}
                        leftSection={<IconLogout size={22} stroke={1.6} />}
                        onClick={() => void logout()}
                        py="md"
                        c="red"
                    />
                </Stack>
            </Card>
        </>
    );
}

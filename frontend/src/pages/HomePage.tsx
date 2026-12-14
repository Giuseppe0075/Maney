import { Link } from 'react-router-dom';
import { Button, Group, Text } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { PublicLayout } from '../components/layout/PublicLayout';

/** Public landing page. */
export function HomePage() {
    const { t } = useTranslation();
    return (
        <PublicLayout title={t('home.title')} subtitle={t('home.subtitle')}>
            <Text c="dimmed" ta="center">
                {t('home.body')}
            </Text>
            <Group grow>
                <Button component={Link} to="/login">
                    {t('home.login')}
                </Button>
                <Button component={Link} to="/register" variant="default">
                    {t('home.register')}
                </Button>
            </Group>
        </PublicLayout>
    );
}

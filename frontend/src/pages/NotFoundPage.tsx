import { Link } from 'react-router-dom';
import { Button } from '@mantine/core';
import { IconMapOff } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { Empty } from '../components/states';

export function NotFoundPage() {
    const { t } = useTranslation();
    return (
        <Empty title={t('notFound.title')} description={t('notFound.detail')} icon={<IconMapOff size={32} stroke={1.5} />}>
            <Button component={Link} to="/">
                {t('notFound.home')}
            </Button>
        </Empty>
    );
}

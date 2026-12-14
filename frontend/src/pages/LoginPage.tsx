import { useState, type FormEvent } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { Alert, Anchor, Button, PasswordInput, Stack, Text, TextInput } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { authApi } from '../api/auth';
import { ApiError } from '../api/client';
import { PublicLayout } from '../components/layout/PublicLayout';
import type { LoginRequest } from '../types/auth';

export function LoginPage() {
    const { t } = useTranslation();
    const navigate = useNavigate();
    const location = useLocation();
    const [credentials, setCredentials] = useState<LoginRequest>({ email: '', password: '' });
    const [error, setError] = useState<string | null>(null);
    const [loading, setLoading] = useState(false);
    const registered = (location.state as { registered?: boolean } | null)?.registered === true;
    const from = (location.state as { from?: string } | null)?.from;

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        setError(null);
        setLoading(true);
        try {
            await authApi.login(credentials);
            navigate(from && from !== '/login' ? from : '/', { replace: true });
        } catch (err) {
            if (err instanceof ApiError && err.status === 429) setError(t('auth.login.tooMany'));
            else if (err instanceof ApiError) setError(t('auth.login.invalid'));
            else setError(t('errors.network'));
        } finally {
            setLoading(false);
        }
    };

    return (
        <PublicLayout title={t('auth.login.title')} subtitle={t('auth.login.subtitle')}>
            <form onSubmit={submit}>
                <Stack gap="md">
                    {registered && (
                        <Alert color="teal" variant="light">
                            {t('auth.register.success')}
                        </Alert>
                    )}
                    <TextInput
                        label={t('auth.email')}
                        type="email"
                        placeholder={t('auth.emailPlaceholder')}
                        autoComplete="email"
                        required
                        value={credentials.email}
                        onChange={e => {
                            const email = e.currentTarget.value;
                            setCredentials(c => ({ ...c, email }));
                        }}
                    />
                    <PasswordInput
                        label={t('auth.password')}
                        placeholder={t('auth.passwordPlaceholder')}
                        autoComplete="current-password"
                        required
                        value={credentials.password}
                        onChange={e => {
                            const password = e.currentTarget.value;
                            setCredentials(c => ({ ...c, password }));
                        }}
                    />
                    {error && (
                        <Alert color="red" variant="light" role="alert">
                            {error}
                        </Alert>
                    )}
                    <Button type="submit" loading={loading} fullWidth size="md">
                        {t('auth.login.submit')}
                    </Button>
                    <Text size="sm" ta="center">
                        {t('auth.login.noAccount')}{' '}
                        <Anchor component={Link} to="/register">
                            {t('auth.login.registerLink')}
                        </Anchor>
                    </Text>
                </Stack>
            </form>
        </PublicLayout>
    );
}

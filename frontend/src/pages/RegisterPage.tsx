import { useState, type ChangeEvent, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Alert, Anchor, Button, PasswordInput, Stack, Text, TextInput } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { authApi } from '../api/auth';
import { ApiError } from '../api/client';
import { PublicLayout } from '../components/layout/PublicLayout';
import type { RegisterRequest } from '../types/auth';

interface RegisterForm extends RegisterRequest {
    confirmPassword: string;
}

const MIN_PASSWORD = 8;

export function RegisterPage() {
    const { t } = useTranslation();
    const navigate = useNavigate();
    const [form, setForm] = useState<RegisterForm>({ username: '', email: '', password: '', confirmPassword: '' });
    const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
    const [error, setError] = useState<string | null>(null);
    const [loading, setLoading] = useState(false);

    const set = (field: keyof RegisterForm) => (event: ChangeEvent<HTMLInputElement>) => {
        const value = event.currentTarget.value;
        setForm(f => ({ ...f, [field]: value }));
    };

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        setError(null);
        const errors: Record<string, string> = {};
        if (form.password.length < MIN_PASSWORD) errors.password = t('auth.register.tooShort', { count: MIN_PASSWORD });
        if (form.password !== form.confirmPassword) errors.confirmPassword = t('auth.register.mismatch');
        setFieldErrors(errors);
        if (Object.keys(errors).length > 0) return;

        setLoading(true);
        try {
            await authApi.register({ username: form.username, email: form.email, password: form.password });
            navigate('/login', { state: { registered: true } });
        } catch (err) {
            if (err instanceof ApiError && err.status === 403) setError(t('auth.register.closed'));
            else if (err instanceof ApiError && err.status === 409) setError(t('auth.register.exists'));
            else if (err instanceof ApiError && Object.keys(err.fieldErrors).length > 0) {
                setFieldErrors(err.fieldErrors);
                setError(t('errors.checkFields'));
            } else if (err instanceof ApiError) setError(t('auth.register.failed'));
            else setError(t('errors.network'));
        } finally {
            setLoading(false);
        }
    };

    return (
        <PublicLayout title={t('auth.register.title')} subtitle={t('auth.register.subtitle')}>
            <form onSubmit={submit}>
                <Stack gap="md">
                    <TextInput
                        label={t('auth.username')}
                        placeholder={t('auth.usernamePlaceholder')}
                        autoComplete="username"
                        required
                        minLength={3}
                        maxLength={50}
                        value={form.username}
                        onChange={set('username')}
                        error={fieldErrors.username}
                    />
                    <TextInput
                        label={t('auth.email')}
                        type="email"
                        placeholder={t('auth.emailPlaceholder')}
                        autoComplete="email"
                        required
                        value={form.email}
                        onChange={set('email')}
                        error={fieldErrors.email}
                    />
                    <PasswordInput
                        label={t('auth.password')}
                        placeholder={t('auth.register.passwordPlaceholder', { count: MIN_PASSWORD })}
                        autoComplete="new-password"
                        required
                        value={form.password}
                        onChange={set('password')}
                        error={fieldErrors.password}
                    />
                    <PasswordInput
                        label={t('auth.register.confirmPassword')}
                        placeholder={t('auth.register.confirmPlaceholder')}
                        autoComplete="new-password"
                        required
                        value={form.confirmPassword}
                        onChange={set('confirmPassword')}
                        error={fieldErrors.confirmPassword}
                    />
                    {error && (
                        <Alert color="red" variant="light" role="alert">
                            {error}
                        </Alert>
                    )}
                    <Button type="submit" loading={loading} fullWidth size="md">
                        {t('auth.register.submit')}
                    </Button>
                    <Text size="sm" ta="center">
                        {t('auth.register.haveAccount')}{' '}
                        <Anchor component={Link} to="/login">
                            {t('auth.register.loginLink')}
                        </Anchor>
                    </Text>
                </Stack>
            </form>
        </PublicLayout>
    );
}

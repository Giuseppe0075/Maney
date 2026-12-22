import { useState, type FormEvent, type ReactNode } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { authApi } from '../api/auth';
import { ApiError, errorCode } from '../api/client';
import { useRoom } from '../app/useRoom';
import type { Room } from '../app/paths';
import { queryClient } from '../data/client';
import { LANGUAGES } from '../i18n';
import { monthOf, today } from '../utils/format';
import { claimBrowser, lastAddress } from '../utils/lastView';
import { Button } from '../ui/Button';
import { TextField } from '../ui/Field';
import { Segmented } from '../ui/Segmented';
import { Note } from '../ui/States';

function Frame({ room, title, subtitle, children }: { room: Room; title: string; subtitle: string; children: ReactNode }) {
    const { t, i18n } = useTranslation();
    useRoom(room);
    return (
        <div className="grid min-h-dvh bg-stage md:grid-cols-[1.1fr_1fr]">
            <div className="flex flex-col justify-between gap-10 p-6 md:p-12">
                <p className="display text-2xl">maney</p>
                <div>
                    <h1 className="display max-w-lg text-5xl md:text-7xl">{title}</h1>
                    <p className="stage-2 mt-4 text-lg">{subtitle}</p>
                </div>
                <Segmented
                    onStage
                    size="sm"
                    className="self-start max-md:hidden"
                    label={t('language.label')}
                    value={i18n.resolvedLanguage === 'en' ? 'en' : 'it'}
                    options={LANGUAGES.map(value => ({ value, label: t(`language.${value}`) }))}
                    onChange={value => void i18n.changeLanguage(value)}
                />
            </div>
            <div className="flex items-center rounded-t-4xl bg-bg p-6 md:m-3 md:rounded-4xl md:p-12">
                <div className="mx-auto w-full max-w-sm">{children}</div>
            </div>
        </div>
    );
}

const link = 'font-semibold underline decoration-2 underline-offset-4';

export function LoginPage() {
    const { t } = useTranslation();
    const navigate = useNavigate();
    const state = useLocation().state as { registered?: boolean; from?: string } | null;
    const [email, setEmail] = useState('');
    const [password, setPassword] = useState('');
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        setError(null);
        setBusy(true);
        try {
            const user = await authApi.login({ email, password });
            const someoneElse = claimBrowser(user.id);
            queryClient.clear();
            navigate(state?.from && state.from !== '/login' && !someoneElse ? state.from : (lastAddress(monthOf(today())) ?? '/'), { replace: true });
        } catch (err) {
            if (err instanceof ApiError && err.status === 429) setError(t('auth.login.tooMany'));
            else if (err instanceof ApiError) setError(t('auth.login.invalid'));
            else setError(t('errors.network'));
        } finally {
            setBusy(false);
        }
    };

    return (
        <Frame room="worth" title={t('auth.login.title')} subtitle={t('auth.login.subtitle')}>
            <form onSubmit={submit} className="grid gap-5">
                {state?.registered && <Note title={t('auth.register.success')} />}
                <TextField label={t('auth.email')} type="email" autoComplete="email" required placeholder={t('auth.emailPlaceholder')} value={email} onChange={setEmail} />
                <TextField label={t('auth.password')} type="password" autoComplete="current-password" required value={password} onChange={setPassword} />
                {error && <Note kind="error">{error}</Note>}
                <Button type="submit" variant="solid" size="lg" busy={busy}>
                    {t('auth.login.submit')}
                </Button>
                <p className="text-center text-sm text-ink-2">
                    {t('auth.login.noAccount')}{' '}
                    <Link to="/register" className={link}>
                        {t('auth.login.registerLink')}
                    </Link>
                </p>
            </form>
        </Frame>
    );
}

const MIN_PASSWORD = 8;

export function RegisterPage() {
    const { t } = useTranslation();
    const navigate = useNavigate();
    const [form, setForm] = useState({ username: '', email: '', password: '', confirm: '' });
    const [fields, setFields] = useState<Record<string, string>>({});
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const set = (field: keyof typeof form) => (value: string) => setForm(f => ({ ...f, [field]: value }));

    const submit = async (event: FormEvent) => {
        event.preventDefault();
        setError(null);
        const errors: Record<string, string> = {};
        if (form.password.length < MIN_PASSWORD) errors.password = t('auth.register.tooShort', { count: MIN_PASSWORD });
        if (form.password !== form.confirm) errors.confirm = t('auth.register.mismatch');
        setFields(errors);
        if (Object.keys(errors).length > 0) return;
        setBusy(true);
        try {
            await authApi.register({ username: form.username, email: form.email, password: form.password });
            navigate('/login', { state: { registered: true } });
        } catch (err) {
            const code = errorCode(err);
            if (code === 'REGISTRATION_CLOSED' || code === 'DUPLICATE_EMAIL') setError(t(`errors.codes.${code}`));
            else if (err instanceof ApiError && Object.keys(err.fieldErrors).length > 0) {
                setFields(err.fieldErrors);
                setError(t('errors.checkFields'));
            } else if (err instanceof ApiError) setError(t('auth.register.failed'));
            else setError(t('errors.network'));
        } finally {
            setBusy(false);
        }
    };

    return (
        <Frame room="invest" title={t('auth.register.title')} subtitle={t('auth.register.subtitle')}>
            <form onSubmit={submit} className="grid gap-5">
                <TextField label={t('auth.username')} autoComplete="username" required minLength={3} maxLength={50} value={form.username} onChange={set('username')} error={fields.username} />
                <TextField label={t('auth.email')} type="email" autoComplete="email" required placeholder={t('auth.emailPlaceholder')} value={form.email} onChange={set('email')} error={fields.email} />
                <TextField
                    label={t('auth.password')}
                    type="password"
                    autoComplete="new-password"
                    required
                    hint={t('auth.register.passwordPlaceholder', { count: MIN_PASSWORD })}
                    value={form.password}
                    onChange={set('password')}
                    error={fields.password}
                />
                <TextField label={t('auth.register.confirmPassword')} type="password" autoComplete="new-password" required value={form.confirm} onChange={set('confirm')} error={fields.confirm} />
                {error && <Note kind="error">{error}</Note>}
                <Button type="submit" variant="solid" size="lg" busy={busy}>
                    {t('auth.register.submit')}
                </Button>
                <p className="text-center text-sm text-ink-2">
                    {t('auth.register.haveAccount')}{' '}
                    <Link to="/login" className={link}>
                        {t('auth.register.loginLink')}
                    </Link>
                </p>
            </form>
        </Frame>
    );
}

import { useState, type FormEvent, type ReactNode } from 'react';
import { useNavigate } from 'react-router-dom';
import { IconLogout } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { authApi } from '../../api/auth';
import { demoApi } from '../../api/demo';
import { PATHS } from '../../app/paths';
import { setScheme, useSchemeChoice } from '../../app/scheme';
import { useSession } from '../../data/session';
import { useAction } from '../../data/useAction';
import { Frame } from '../../features/manage/Frame';
import { LANGUAGES, type Language } from '../../i18n';
import { confirmsDeletion } from '../../utils/confirm';
import { setAmountsHidden, useAmountsHidden } from '../../utils/hideAmounts';
import { Button } from '../../ui/Button';
import { confirm } from '../../ui/confirm';
import { SwitchField, TextField } from '../../ui/Field';
import { Segmented } from '../../ui/Segmented';
import { Sheet } from '../../ui/Sheet';
import { Note } from '../../ui/States';

const SCHEMES = ['auto', 'light', 'dark'] as const;

export function SettingsPage() {
    const { t, i18n } = useTranslation();
    const navigate = useNavigate();
    const { user, logout } = useSession();
    const scheme = useSchemeChoice();
    const hidden = useAmountsHidden();
    const action = useAction();
    const [deleting, setDeleting] = useState(false);

    const reset = async () => {
        if (!(await confirm({ title: t('settings.demo.confirmTitle'), message: t('settings.demo.confirm'), action: t('settings.demo.submit'), danger: true }))) return;
        if (await action.run(() => demoApi.reset(), t('settings.demo.done'))) navigate(PATHS.today);
    };

    return (
        <Frame
            place="settings"
            note={`${user.username} · ${user.email}`}
            action={
                <Button variant="stage" onClick={() => void logout()}>
                    <IconLogout size={18} />
                    {t('nav.logout')}
                </Button>
            }
        >
            <div className="max-w-2xl">
                <Row title={t('settings.language')}>
                    <Segmented label={t('settings.language')} value={(i18n.resolvedLanguage ?? 'it') as Language} onChange={value => void i18n.changeLanguage(value)} options={LANGUAGES.map(value => ({ value, label: t(`language.${value}`) }))} />
                </Row>
                <Row title={t('settings.theme')}>
                    <Segmented label={t('settings.theme')} value={scheme} onChange={setScheme} options={SCHEMES.map(value => ({ value, label: t(`theme.${value}`) }))} />
                </Row>
                <div className="border-b border-line py-5">
                    <SwitchField label={t('manage.settings.hide')} hint={t('manage.settings.hideHint')} checked={hidden} onChange={setAmountsHidden} />
                </div>
                {user.demo && (
                    <Row title={t('settings.demo.title')} note={t('settings.demo.intro')}>
                        <Button busy={action.busy} onClick={() => void reset()}>
                            {t('settings.demo.open')}
                        </Button>
                    </Row>
                )}
                <Row title={t('settings.deleteData.title')} note={t('settings.deleteData.intro')}>
                    <Button className="text-down" onClick={() => setDeleting(true)}>
                        {t('settings.deleteData.open')}
                    </Button>
                </Row>
            </div>
            <Sheet open={deleting} onClose={() => setDeleting(false)} title={t('settings.deleteData.confirmTitle')}>
                {deleting && <DeleteData onDone={() => navigate(PATHS.today)} />}
            </Sheet>
        </Frame>
    );
}

function Row({ title, note, children }: { title: string; note?: string; children: ReactNode }) {
    return (
        <div className="flex flex-wrap items-center justify-between gap-x-8 gap-y-3 border-b border-line py-5 last:border-0">
            <div className="max-w-sm">
                <h2 className="font-semibold">{title}</h2>
                {note && <p className="mt-0.5 text-sm text-ink-2">{note}</p>}
            </div>
            {children}
        </div>
    );
}

/** Deletes everything the person entered: a word has to be typed first. The login stays. */
function DeleteData({ onDone }: { onDone: () => void }) {
    const { t } = useTranslation();
    const action = useAction();
    const [typed, setTyped] = useState('');
    const word = t('settings.deleteData.word');
    const submit = async (event: FormEvent) => {
        event.preventDefault();
        if (confirmsDeletion(typed, word) && (await action.run(() => authApi.deleteData(), t('settings.deleteData.done')))) onDone();
    };
    return (
        <form onSubmit={submit} className="grid gap-5">
            <div>
                <p>{t('settings.deleteData.goes')}</p>
                <ul className="mt-2 list-disc pl-5">
                    <li>{t('settings.deleteData.goesLedger')}</li>
                    <li>{t('settings.deleteData.goesCategories')}</li>
                    <li>{t('settings.deleteData.goesRest')}</li>
                </ul>
            </div>
            <p className="text-ink-2">{t('settings.deleteData.stays')}</p>
            <Note kind="warn" title={t('settings.deleteData.irreversible')} />
            <TextField label={t('settings.deleteData.typeLabel', { word })} value={typed} onChange={setTyped} autoComplete="off" autoFocus />
            <Button type="submit" variant="danger" size="lg" busy={action.busy} disabled={!confirmsDeletion(typed, word)}>
                {t('settings.deleteData.submit')}
            </Button>
        </form>
    );
}

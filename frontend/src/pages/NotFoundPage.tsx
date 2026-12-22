import { useTranslation } from 'react-i18next';
import { ButtonLink } from '../ui/Button';

export function NotFoundPage() {
    const { t } = useTranslation();
    return (
        <div className="bg-stage">
            <div className="page grid min-h-[60dvh] content-center justify-items-start gap-5 py-16">
                <h1 className="display text-5xl md:text-7xl">{t('notFound.title')}</h1>
                <p className="stage-2 max-w-md text-lg">{t('shell.notFound')}</p>
                <ButtonLink to="/" variant="solid">
                    {t('shell.rooms.today')}
                </ButtonLink>
            </div>
        </div>
    );
}

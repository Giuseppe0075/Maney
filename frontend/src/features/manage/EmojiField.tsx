import { Popover } from '@base-ui/react/popover';
import { IconMoodSmile } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { cx } from '../../ui/cx';

/** A short palette; any other emoji can be typed or pasted. */
const EMOJIS = [
    '🛒', '🍸', '🍕', '☕', '🍽️', '🥖', '🏠', '🔌', '💡', '🚰', '🧹', '🛋️',
    '🚙', '⛽', '🅿️', '🚊', '🚕', '✈️', '🏨', '🧳', '🎾', '🏋️', '⚽', '🚴',
    '👕', '👟', '💇', '💊', '⚕️', '🦷', '🎁', '🎉', '🎭', '🎬', '🎮', '📚',
    '💻', '📱', '🔁', '📦', '🐶', '👶', '🎓', '🏦', '💼', '💰', '📈', '🧾',
    '💳', '🔧', '🌱', '❤️', '🎵', '🏥', '🛡️', '💸', '🍷', '🍔', '🧸', '🗂️',
];

export function EmojiField({ value, onChange }: { value: string; onChange: (emoji: string) => void }) {
    const { t } = useTranslation();
    return (
        <Popover.Root>
            <div>
                <span className="mb-1.5 block text-sm font-semibold">{t('categories.emoji')}</span>
                <Popover.Trigger aria-label={t('categories.emojiPick')} className="grid size-12 place-items-center rounded-2xl bg-fill text-2xl transition-colors hover:bg-fill-2">
                    {value || <IconMoodSmile size={22} className="text-ink-2" />}
                </Popover.Trigger>
            </div>
            <Popover.Portal>
                <Popover.Positioner sideOffset={8} align="start" className="z-75">
                    <Popover.Popup className="pop w-[min(22rem,calc(100vw-2rem))] p-3">
                        <div className="grid grid-cols-8 gap-0.5">
                            {EMOJIS.map(emoji => (
                                <Popover.Close key={emoji} aria-label={emoji} aria-pressed={emoji === value} onClick={() => onChange(emoji)} className={cx('grid aspect-square place-items-center rounded-xl text-xl hover:bg-fill', emoji === value && 'bg-fill-2')}>
                                    {emoji}
                                </Popover.Close>
                            ))}
                        </div>
                        <div className="mt-2 flex items-center gap-2">
                            <input
                                aria-label={t('categories.emojiTyped')}
                                placeholder={t('categories.emojiTyped')}
                                maxLength={16}
                                value={value}
                                onChange={event => onChange(event.currentTarget.value)}
                                className="h-10 min-w-0 flex-1 rounded-xl bg-fill px-3 text-base outline-none focus:outline-2 focus:outline-ink sm:text-sm"
                            />
                            <Popover.Close onClick={() => onChange('')} className="h-10 rounded-full px-3 text-sm font-semibold hover:bg-fill">
                                {t('categories.noEmoji')}
                            </Popover.Close>
                        </div>
                    </Popover.Popup>
                </Popover.Positioner>
            </Popover.Portal>
        </Popover.Root>
    );
}

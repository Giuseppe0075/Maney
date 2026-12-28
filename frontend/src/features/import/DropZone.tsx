import { useState } from 'react';
import { IconFileTypeCsv, IconFileTypeXls, IconUpload } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { cx } from '../../ui/cx';

const CSV_FILES = '.csv,text/csv,text/plain';
const EXCEL_FILES = '.xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';

interface Props {
    fileName: string | null;
    hint?: string;
    error?: string | null;
    disabled?: boolean;
    /** Excel workbooks are read too. */
    excel?: boolean;
    /** On the coloured stage: tinted with its ink. */
    onStage?: boolean;
    onFile: (file: File) => void;
}

/** Choose a file or drop it here. */
export function DropZone({ fileName, hint, error, disabled, excel, onStage, onFile }: Props) {
    const { t } = useTranslation();
    const [over, setOver] = useState(false);
    const Icon = !fileName ? IconUpload : /\.xlsx$/i.test(fileName) ? IconFileTypeXls : IconFileTypeCsv;
    return (
        <div>
            <label
                onDragOver={event => {
                    event.preventDefault();
                    setOver(true);
                }}
                onDragLeave={() => setOver(false)}
                onDrop={event => {
                    event.preventDefault();
                    setOver(false);
                    const file = event.dataTransfer.files.item(0);
                    if (file && !disabled) onFile(file);
                }}
                className={cx(
                    'flex cursor-pointer items-center gap-4 rounded-3xl border-2 border-dashed px-5 py-6 transition-colors has-focus-visible:outline-2 has-focus-visible:outline-offset-2 has-focus-visible:outline-focus md:px-7 md:py-8',
                    onStage ? 'border-ink/30 hover:bg-ink/6' : 'border-line hover:bg-fill',
                    over && 'border-ink bg-ink/8',
                    disabled && 'pointer-events-none opacity-50',
                )}
            >
                <span className={cx('grid size-12 shrink-0 place-items-center rounded-full', fileName ? 'bg-ink text-bg' : onStage ? 'stage-fill' : 'bg-fill')}>
                    <Icon size={22} />
                </span>
                <span className="min-w-0">
                    <span className="block text-[1.0625rem] font-semibold wrap-anywhere">{fileName ?? t(excel ? 'manage.import.dropExcel' : 'manage.import.drop')}</span>
                    <span className={cx('block text-sm', onStage ? 'stage-2' : 'text-ink-2')}>{fileName ? t('manage.import.replace') : hint}</span>
                </span>
                <input
                    type="file"
                    accept={excel ? `${CSV_FILES},${EXCEL_FILES}` : CSV_FILES}
                    aria-label={t(excel ? 'import.fileExcel' : 'import.file')}
                    disabled={disabled}
                    className="sr-only"
                    onChange={event => {
                        const file = event.currentTarget.files?.item(0);
                        // The same file can be picked again after fixing it.
                        event.currentTarget.value = '';
                        if (file) onFile(file);
                    }}
                />
            </label>
            {error && (
                <p role="alert" className="mt-2 text-sm font-semibold text-down">
                    {error}
                </p>
            )}
        </div>
    );
}

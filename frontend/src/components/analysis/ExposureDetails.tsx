import { useCallback, useState } from 'react';
import { Alert, Anchor, Button, Divider, Group, SimpleGrid, Stack, Text, Title, Tooltip, VisuallyHidden } from '@mantine/core';
import { IconAlertTriangle, IconExternalLink } from '@tabler/icons-react';
import type { TFunction } from 'i18next';
import { useTranslation } from 'react-i18next';
import { instrumentsApi } from '../../api/instruments';
import { useLoad } from '../../hooks/useLoad';
import type { ExposureWeight, InstrumentExposure } from '../../types/analysis';
import type { AssetClass } from '../../types/investments';
import { countryName } from '../../utils/countries';
import {
    automaticPending,
    exposureListState,
    exposureMode,
    exposureRead,
    type ExposureList,
    type ExposureListState,
    type ExposureMode,
} from '../../utils/exposureSource';
import { useFormat } from '../../utils/format';
import { ErrorAlert, LoadingState } from '../states';
import { sectorLabel } from './labels';

/** A link that opens in a new tab, with the arrow and the hidden "opens in a new tab". */
function ExternalLink({ href, label }: { href: string; label: string }) {
    const { t } = useTranslation();
    return (
        <Anchor href={href} target="_blank" rel="noopener noreferrer" size="xs" style={{ overflowWrap: 'anywhere' }}>
            <Group component="span" gap={4} wrap="nowrap" display="inline-flex">
                {label}
                <IconExternalLink size={12} aria-hidden />
                <VisuallyHidden>{` (${t('exposure.source.newTab')})`}</VisuallyHidden>
            </Group>
        </Anchor>
    );
}

/** Where the weights are read from and how fresh they are: the issuer's page, or justETF's profile. */
function SourceHeader({ exposure }: { exposure: InstrumentExposure }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    // The age is as of when the details were opened.
    const [now] = useState(() => Date.now());
    const read = exposureRead(exposure);
    if (!read) return null;
    const source = exposure.source;
    const issuer = t(`exposure.source.issuers.${source?.issuer ?? 'JUSTETF'}`);
    const url = source ? source.url : exposure.justEtfUrl;
    const line = automaticPending(exposure)
        ? t('exposure.automatic.pendingLine')
        : read.asOf
          ? t('exposure.source.line', { issuer, date: fmt.date(read.asOf) })
          : t('exposure.source.lineNoDate', { issuer });

    return (
        <Stack gap="xs">
            <Stack gap={2} miw={0}>
                <Text size="sm" fw={500}>
                    {line}
                    {read.fetchedAt && (
                        <>
                            {' · '}
                            <Tooltip label={fmt.dateTime(read.fetchedAt)}>
                                <Text span inherit fw={400} c="dimmed">
                                    {t(read.error ? 'exposure.source.attempted' : 'exposure.source.fetched', {
                                        age: fmt.age(read.fetchedAt, now),
                                    })}
                                </Text>
                            </Tooltip>
                        </>
                    )}
                </Text>
                {url && (
                    <ExternalLink href={url} label={source ? t('exposure.source.open', { issuer }) : t('exposure.source.openJustEtf')} />
                )}
            </Stack>
            {read.error && (
                <Alert color="orange" variant="light" icon={<IconAlertTriangle size={18} />} p="xs">
                    <Text size="sm" style={{ overflowWrap: 'anywhere' }}>
                        {t('exposure.source.lastError', { error: read.error })}
                    </Text>
                </Alert>
            )}
        </Stack>
    );
}

/**
 * Why a non-equity instrument needs no sectors: without them the analysis counts it under its asset class. Undefined
 * for equity.
 */
const nonEquitySectorsNote = (t: TFunction, assetClass: AssetClass) =>
    assetClass === 'EQUITY' ? undefined : t('exposure.nonEquitySectors', { name: t(`assetClasses.${assetClass}`) });

/** A list of weights, with the remainder up to 100% ("Altro"). */
function Weights({
    title,
    weights,
    label,
    note,
    empty,
}: {
    title: string;
    weights: ExposureWeight[];
    label: (key: string) => string;
    note?: string;
    /** Shown instead of "no weights" when the list is empty. */
    empty?: string;
}) {
    const { t } = useTranslation();
    const fmt = useFormat();
    // In hundredths, so the sum of 2-decimal weights is exact.
    const total = weights.reduce((sum, w) => sum + Math.round(w.weight * 100), 0) / 100;
    return (
        <Stack gap={6}>
            <Title order={3} size="h5">
                {title}
            </Title>
            {weights.length === 0 ? (
                <Text size="sm" c="dimmed">
                    {empty ?? t('exposure.source.noWeights')}
                </Text>
            ) : (
                <Stack gap={2} component="ul" m={0} p={0} style={{ listStyle: 'none' }}>
                    {weights.map(w => (
                        <Group key={w.key} component="li" justify="space-between" gap="xs" wrap="nowrap">
                            <Text size="sm" truncate>
                                {label(w.key)}
                            </Text>
                            <Text size="sm" style={{ fontVariantNumeric: 'tabular-nums', flexShrink: 0 }}>
                                {fmt.pct(w.weight)}
                            </Text>
                        </Group>
                    ))}
                </Stack>
            )}
            {weights.length > 0 && total < 100 && (
                <Text size="sm" c="dimmed" style={{ fontVariantNumeric: 'tabular-nums' }}>
                    {t('exposure.other', { other: fmt.pct(Math.round((100 - total) * 100) / 100) })}
                </Text>
            )}
            {note && (
                <Text size="xs" c="dimmed">
                    {note}
                </Text>
            )}
        </Stack>
    );
}

/** The note under sectors read from a source that converts them (Vanguard's ICB, justETF's own classification). */
function sectorNote(t: TFunction, exposure: InstrumentExposure): string | undefined {
    if (exposure.sectors.length === 0) return undefined;
    const from = exposure.sectorsOrigin === 'JUSTETF' ? 'JUSTETF' : exposure.sectorsOrigin === 'PAGE' ? exposure.source?.issuer : null;
    if (from === 'VANGUARD') return t('exposure.source.icb');
    if (from === 'JUSTETF') return t('exposure.source.justEtf');
    return undefined;
}

/** Where the weights come from: the issuer's page, or justETF by ISIN. */
type ReadMode = Exclude<ExposureMode, 'manual'>;

/** What a list's state says, under `exposure.source.origin` (issuer's page) or `exposure.automatic.origin`; none when absent. */
const ORIGIN_TEXT: Partial<Record<ExposureListState, 'JUSTETF' | 'TYPED' | 'pending' | 'none'>> = {
    justEtf: 'JUSTETF',
    typed: 'TYPED',
    pending: 'pending',
    missing: 'none',
};

/** Where one list comes from, when it isn't the source in the header. */
function ListOrigin({ mode, list, exposure, used }: { mode: ReadMode; list: ExposureList; exposure: InstrumentExposure; used: boolean }) {
    const { t } = useTranslation();
    const state = exposureListState(exposure, list, used);
    const text = ORIGIN_TEXT[state];
    if (!text) return null;
    return (
        <Stack gap={4}>
            <Text size="xs" c="dimmed">
                {t(`exposure.${mode === 'linked' ? 'source' : 'automatic'}.origin.${text}`)}
            </Text>
            {/* Without an issuer's page, the header already points to the justETF profile. */}
            {mode === 'linked' && state === 'justEtf' && exposure.justEtfUrl && (
                <ExternalLink href={exposure.justEtfUrl} label={t('exposure.source.openJustEtf')} />
            )}
        </Stack>
    );
}

/** The instrument whose weights are shown; the asset class tells whether sectors matter. */
export interface ExposureDetailsInstrument {
    id: number;
    name: string;
    assetClass: AssetClass;
}

/**
 * Country and sector weights of one instrument, read-only: the server reads them from the issuer's fund page or from
 * justETF by ISIN, keeps them up to date and shares them with every user. Shows where each list comes from and how fresh
 * it is.
 */
export function ExposureDetails({ instrument, onClose }: { instrument: ExposureDetailsInstrument; onClose: () => void }) {
    const { t } = useTranslation();
    const fmt = useFormat();
    const loader = useCallback(() => instrumentsApi.exposure(instrument.id), [instrument.id]);
    const loaded = useLoad(loader);
    const exposure = loaded.data;
    if (!exposure) {
        return loaded.error ? <ErrorAlert message={loaded.error} onRetry={loaded.reload} /> : <LoadingState />;
    }
    const mode = exposureMode(exposure);
    const intro =
        mode === 'linked'
            ? t('exposure.source.readOnly')
            : mode === 'automatic'
              ? automaticPending(exposure)
                  ? t('exposure.automatic.pending')
                  : t('exposure.automatic.readOnly')
              : t('exposure.noSource');
    // Without an issuer's page the empty-list text comes from the line below the list, not from "no weights read from the page".
    const empty = mode === 'linked' ? undefined : t('exposure.automatic.noWeights');
    const sectorsUsed = instrument.assetClass === 'EQUITY';

    return (
        <Stack gap="lg">
            {mode === 'manual' ? (
                <Text size="xs" c="dimmed">
                    {exposure.updatedAt ? t('exposure.updated', { date: fmt.dateTime(exposure.updatedAt) }) : t('exposure.never')}
                </Text>
            ) : (
                <SourceHeader exposure={exposure} />
            )}
            <Divider />
            <Stack gap="xs">
                <Text size="sm" c="dimmed">
                    {t('exposure.readOnly')}
                </Text>
                <Text size="sm" c="dimmed">
                    {intro}
                </Text>
            </Stack>
            <SimpleGrid cols={{ base: 1, sm: 2 }} spacing="lg" verticalSpacing="lg">
                <Stack gap="xs">
                    <Weights
                        title={t('exposure.countries')}
                        weights={exposure.countries}
                        label={key => countryName(key, fmt.locale)}
                        empty={empty}
                    />
                    {mode !== 'manual' && <ListOrigin mode={mode} list="countries" exposure={exposure} used />}
                </Stack>
                <Stack gap="xs">
                    <Weights
                        title={t('exposure.sectors')}
                        weights={exposure.sectors}
                        label={key => sectorLabel(t, key)}
                        note={sectorNote(t, exposure)}
                        empty={nonEquitySectorsNote(t, instrument.assetClass) ?? empty}
                    />
                    {mode !== 'manual' && <ListOrigin mode={mode} list="sectors" exposure={exposure} used={sectorsUsed} />}
                </Stack>
            </SimpleGrid>
            <Group justify="flex-end">
                <Button variant="default" onClick={onClose}>
                    {t('common.close')}
                </Button>
            </Group>
        </Stack>
    );
}

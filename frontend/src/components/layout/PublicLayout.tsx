import type { ReactNode } from 'react';
import { Box, Center, Group, Paper, Stack, Text, ThemeIcon, Title } from '@mantine/core';
import { HeaderControls } from './HeaderControls';

/** Centered card for the pages before login (home, login, register), with language and theme controls. */
export function PublicLayout({ title, subtitle, children }: { title: string; subtitle?: string; children: ReactNode }) {
    return (
        <Box mih="100dvh" style={{ paddingTop: 'env(safe-area-inset-top)', paddingBottom: 'env(safe-area-inset-bottom)' }}>
            <Group justify="flex-end" p="sm">
                <HeaderControls />
            </Group>
            <Center px="md" pb="xl">
                <Paper withBorder shadow="sm" radius="lg" p={{ base: 'lg', sm: 'xl' }} w="100%" maw={420}>
                    <Stack gap="lg">
                        <Stack gap={6} align="center">
                            <ThemeIcon size={48} radius="md" aria-hidden>
                                <Text fw={800} fz={26} c="white">
                                    M
                                </Text>
                            </ThemeIcon>
                            <Title order={1} size="h2" ta="center">
                                {title}
                            </Title>
                            {subtitle && (
                                <Text c="dimmed" ta="center">
                                    {subtitle}
                                </Text>
                            )}
                        </Stack>
                        {children}
                    </Stack>
                </Paper>
            </Center>
        </Box>
    );
}

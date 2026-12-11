import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import { VitePWA } from 'vite-plugin-pwa'

/** Mantine teal.7: keep in sync with src/theme.ts and scripts/generate-icons.mjs. */
const THEME_COLOR = '#0ca678'

// https://vitejs.dev/config/
export default defineConfig({
    plugins: [
        react(),
        VitePWA({
            // The app shows a "new version" notification and reloads when the user agrees (PwaUpdater).
            registerType: 'prompt',
            injectRegister: false,
            // The glob below already precaches the icons.
            includeManifestIcons: false,
            manifest: {
                name: 'Maney',
                short_name: 'Maney',
                description: 'Personal finance: accounts, transactions and investments.',
                lang: 'it',
                start_url: '/',
                scope: '/',
                display: 'standalone',
                orientation: 'portrait',
                background_color: '#ffffff',
                theme_color: THEME_COLOR,
                icons: [
                    { src: 'pwa-192x192.png', sizes: '192x192', type: 'image/png' },
                    { src: 'pwa-512x512.png', sizes: '512x512', type: 'image/png' },
                    { src: 'maskable-icon-512x512.png', sizes: '512x512', type: 'image/png', purpose: 'maskable' },
                ],
            },
            workbox: {
                // Precache the app shell only. Nothing under /api is ever cached: the data must always be live.
                globPatterns: ['**/*.{js,css,html,svg,png,woff2}'],
                navigateFallback: '/index.html',
                navigateFallbackDenylist: [/^\/api\//, /^\/actuator\//],
                runtimeCaching: [],
                cleanupOutdatedCaches: true,
            },
        }),
    ],
    build: {
        rollupOptions: {
            output: {
                // Libraries change less often than the app: separate chunks stay cached across releases.
                manualChunks(id: string) {
                    if (!id.includes('node_modules')) return undefined
                    if (id.includes('@mantine') || id.includes('@floating-ui') || id.includes('dayjs')) return 'mantine'
                    if (id.includes('@tabler')) return 'icons'
                    if (id.includes('i18next')) return 'i18n'
                    if (/node_modules\/(react|react-dom|react-router|react-router-dom|scheduler)\//.test(id)) return 'react'
                    return undefined
                },
            },
        },
    },
    server: {
        port: 5176,
        // Same-origin in development too: the browser only talks to Vite, which forwards API calls to Spring Boot.
        proxy: {
            '/api': 'http://localhost:8080',
            '/actuator': 'http://localhost:8080',
        },
    },
})

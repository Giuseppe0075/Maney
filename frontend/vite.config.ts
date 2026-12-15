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
                // Android lists the installed app in its share menu for these files; public/share-target.js receives them.
                // Banking apps label a CSV in different ways, hence the several types.
                share_target: {
                    action: '/share-target',
                    method: 'POST',
                    enctype: 'multipart/form-data',
                    params: {
                        files: [
                            {
                                name: 'file',
                                accept: [
                                    'text/csv',
                                    'text/comma-separated-values',
                                    'application/csv',
                                    'application/vnd.ms-excel',
                                    'text/plain',
                                    '.csv',
                                ],
                            },
                        ],
                    },
                },
                icons: [
                    { src: 'pwa-192x192.png', sizes: '192x192', type: 'image/png' },
                    { src: 'pwa-512x512.png', sizes: '512x512', type: 'image/png' },
                    { src: 'maskable-icon-512x512.png', sizes: '512x512', type: 'image/png', purpose: 'maskable' },
                ],
            },
            workbox: {
                // Precache the app shell only. Nothing under /api is ever cached: the data must always be live.
                globPatterns: ['**/*.{js,css,html,svg,png,woff2}'],
                // Part of the service worker itself: the browser keeps it with the worker, not in the precache.
                importScripts: ['/share-target.js'],
                globIgnores: ['share-target.js'],
                navigateFallback: '/index.html',
                navigateFallbackDenylist: [/^\/api\//, /^\/actuator\//],
                runtimeCaching: [],
                cleanupOutdatedCaches: true,
            },
        }),
    ],
    build: {
        rolldownOptions: {
            output: {
                // Libraries change less often than the app: separate chunks stay cached across releases. A group also
                // takes the dependencies of what it captures, so the higher priorities claim theirs first.
                codeSplitting: {
                    groups: [
                        { name: 'react', priority: 50, test: /node_modules[\\/](react|react-dom|react-router|react-router-dom|scheduler)[\\/]/ },
                        { name: 'i18n', priority: 40, test: /node_modules[\\/](i18next|react-i18next)[\\/]/ },
                        { name: 'icons', priority: 40, test: /node_modules[\\/]@tabler[\\/]/ },
                        // The date pickers (and dayjs) apart from the rest of Mantine: one chunk would pass the size warning.
                        { name: 'mantine-dates', priority: 36, test: /node_modules[\\/](@mantine[\\/]dates|dayjs)[\\/]/ },
                        { name: 'mantine', priority: 35, test: /node_modules[\\/](@mantine[\\/](?!charts)|@floating-ui)/ },
                        // Charts (Recharts and the d3 modules it draws with) are only needed by the pages with charts, loaded
                        // on demand; two chunks keep each under the size warning.
                        { name: 'charts-d3', priority: 32, test: /node_modules[\\/](victory-vendor|d3-[a-z-]+|internmap)[\\/]/ },
                        { name: 'charts', priority: 30, test: /node_modules[\\/](@mantine[\\/]charts|recharts)[\\/]/ },
                    ],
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

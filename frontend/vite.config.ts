import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// https://vitejs.dev/config/
export default defineConfig({
    plugins: [react()],
    server: {
        port: 5176,
        // Same-origin in development too: the browser only talks to Vite, which forwards API calls to Spring Boot.
        proxy: {
            '/api': 'http://localhost:8080',
            '/actuator': 'http://localhost:8080',
        },
    },
})

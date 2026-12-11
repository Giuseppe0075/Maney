/// <reference types="vite/client" />
/// <reference types="vite-plugin-pwa/react" />

interface ImportMetaEnv {
    /** Optional override of the API base path (default "/api"). */
    readonly VITE_API_BASE?: string;
}

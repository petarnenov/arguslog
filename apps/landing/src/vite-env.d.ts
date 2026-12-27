/// <reference types="vite/client" />

interface ImportMetaEnv {
  readonly VITE_API_BASE_URL?: string;
  readonly VITE_APP_BASE_URL?: string;
  readonly VITE_DOGFOOD_DSN?: string;
  readonly VITE_RELEASE?: string;
  readonly VITE_STATUS_API_URL?: string;
  readonly VITE_STATUS_INGEST_URL?: string;
  readonly VITE_STATUS_MCP_URL?: string;
  readonly VITE_STATUS_WEB_URL?: string;
  readonly VITE_STATUS_LANDING_URL?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}

/** Shape of window.__ARGUSLOG_CONFIG__ as set by /runtime-config.js; env.ts treats blank as unset. */
interface ArguslogRuntimeConfig {
  apiBaseUrl?: string;
  appBaseUrl?: string;
  dogfoodDsn?: string;
  release?: string;
  statusApiUrl?: string;
  statusIngestUrl?: string;
  statusMcpUrl?: string;
  statusWebUrl?: string;
  statusLandingUrl?: string;
}

interface Window {
  __ARGUSLOG_CONFIG__?: ArguslogRuntimeConfig;
}

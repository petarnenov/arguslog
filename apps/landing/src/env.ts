import { z } from 'zod';

/**
 * Each setting resolves from window.__ARGUSLOG_CONFIG__ (public/runtime-config.js, replaceable
 * per deployment), then from the build-time VITE_* value, then from the schema default. Blank
 * values count as unset. Same precedence as apps/web/src/env.ts.
 */
function pickRuntime(key: keyof ArguslogRuntimeConfig): string | undefined {
  if (typeof window === 'undefined') return undefined;
  const raw = window.__ARGUSLOG_CONFIG__?.[key];
  if (typeof raw !== 'string') return undefined;
  const trimmed = raw.trim();
  return trimmed.length === 0 ? undefined : trimmed;
}

function resolve(
  runtimeKey: keyof ArguslogRuntimeConfig,
  buildTime: string | undefined,
): string | undefined {
  return pickRuntime(runtimeKey) ?? (buildTime?.trim() ? buildTime : undefined);
}

const envSchema = z.object({
  /** Where to fetch the platforms catalog from. */
  VITE_API_BASE_URL: z.string().url().default('http://localhost:8081'),
  /** Where the "Get started" CTA points (the dashboard). */
  VITE_APP_BASE_URL: z.string().url().default('http://localhost:5173'),
  /** Optional dogfood DSN — when set, the landing emits its own errors back into Arguslog. */
  VITE_DOGFOOD_DSN: z.string().optional(),
  VITE_RELEASE: z.string().default('dev'),
  /** Health endpoints probed by the public status page. */
  VITE_STATUS_API_URL: z.string().url().default('https://api.arguslog.org/actuator/health'),
  VITE_STATUS_INGEST_URL: z.string().url().default('https://ingest.arguslog.org/actuator/health'),
  VITE_STATUS_MCP_URL: z.string().url().default('https://mcp.arguslog.org/healthz'),
  VITE_STATUS_WEB_URL: z.string().url().default('https://app.arguslog.org/healthz'),
  VITE_STATUS_LANDING_URL: z.string().url().default('https://www.arguslog.org/healthz'),
});

export const env = envSchema.parse({
  VITE_API_BASE_URL: resolve('apiBaseUrl', import.meta.env.VITE_API_BASE_URL),
  VITE_APP_BASE_URL: resolve('appBaseUrl', import.meta.env.VITE_APP_BASE_URL),
  VITE_DOGFOOD_DSN: resolve('dogfoodDsn', import.meta.env.VITE_DOGFOOD_DSN),
  VITE_RELEASE: resolve('release', import.meta.env.VITE_RELEASE),
  VITE_STATUS_API_URL: resolve('statusApiUrl', import.meta.env.VITE_STATUS_API_URL),
  VITE_STATUS_INGEST_URL: resolve('statusIngestUrl', import.meta.env.VITE_STATUS_INGEST_URL),
  VITE_STATUS_MCP_URL: resolve('statusMcpUrl', import.meta.env.VITE_STATUS_MCP_URL),
  VITE_STATUS_WEB_URL: resolve('statusWebUrl', import.meta.env.VITE_STATUS_WEB_URL),
  VITE_STATUS_LANDING_URL: resolve('statusLandingUrl', import.meta.env.VITE_STATUS_LANDING_URL),
});

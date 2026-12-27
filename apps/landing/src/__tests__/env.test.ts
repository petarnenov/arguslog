import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

interface Setting {
  envKey: string;
  runtimeKey: keyof ArguslogRuntimeConfig;
  defaultValue: string | undefined;
}

const SETTINGS: Setting[] = [
  {
    envKey: 'VITE_API_BASE_URL',
    runtimeKey: 'apiBaseUrl',
    defaultValue: 'http://localhost:8081',
  },
  {
    envKey: 'VITE_APP_BASE_URL',
    runtimeKey: 'appBaseUrl',
    defaultValue: 'http://localhost:5173',
  },
  { envKey: 'VITE_DOGFOOD_DSN', runtimeKey: 'dogfoodDsn', defaultValue: undefined },
  { envKey: 'VITE_RELEASE', runtimeKey: 'release', defaultValue: 'dev' },
  {
    envKey: 'VITE_STATUS_API_URL',
    runtimeKey: 'statusApiUrl',
    defaultValue: 'https://api.arguslog.org/actuator/health',
  },
  {
    envKey: 'VITE_STATUS_INGEST_URL',
    runtimeKey: 'statusIngestUrl',
    defaultValue: 'https://ingest.arguslog.org/actuator/health',
  },
  {
    envKey: 'VITE_STATUS_MCP_URL',
    runtimeKey: 'statusMcpUrl',
    defaultValue: 'https://mcp.arguslog.org/healthz',
  },
  {
    envKey: 'VITE_STATUS_WEB_URL',
    runtimeKey: 'statusWebUrl',
    defaultValue: 'https://app.arguslog.org/healthz',
  },
  {
    envKey: 'VITE_STATUS_LANDING_URL',
    runtimeKey: 'statusLandingUrl',
    defaultValue: 'https://www.arguslog.org/healthz',
  },
];

const RUNTIME_VALUE = 'https://runtime.example.test/value';
const BUILD_VALUE = 'https://build.example.test/value';
const BLANK_VALUES = ['', '  \t\n '];

async function loadEnv(): Promise<Record<string, string | undefined>> {
  vi.resetModules();
  return (await import('../env')).env;
}

describe.each(SETTINGS)('$envKey', ({ envKey, runtimeKey, defaultValue }) => {
  beforeEach(() => {
    for (const setting of SETTINGS) vi.stubEnv(setting.envKey, undefined);
  });
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.unstubAllEnvs();
    delete window.__ARGUSLOG_CONFIG__;
  });

  it('takes the run-time value over the build-time value', async () => {
    vi.stubEnv(envKey, BUILD_VALUE);
    window.__ARGUSLOG_CONFIG__ = { [runtimeKey]: RUNTIME_VALUE };

    expect((await loadEnv())[envKey]).toBe(RUNTIME_VALUE);
  });

  it('trims the run-time value', async () => {
    window.__ARGUSLOG_CONFIG__ = { [runtimeKey]: `  ${RUNTIME_VALUE}\n` };

    expect((await loadEnv())[envKey]).toBe(RUNTIME_VALUE);
  });

  it('takes the build-time value when there is no run-time config', async () => {
    vi.stubEnv(envKey, BUILD_VALUE);

    expect((await loadEnv())[envKey]).toBe(BUILD_VALUE);
  });

  it.each(BLANK_VALUES)('treats the run-time value %j as unset', async (blank) => {
    vi.stubEnv(envKey, BUILD_VALUE);
    window.__ARGUSLOG_CONFIG__ = { [runtimeKey]: blank };

    expect((await loadEnv())[envKey]).toBe(BUILD_VALUE);
  });

  it('uses the default when neither source is set', async () => {
    window.__ARGUSLOG_CONFIG__ = {};

    expect((await loadEnv())[envKey]).toBe(defaultValue);
  });

  it.each(BLANK_VALUES)('treats the build-time value %j as unset', async (blank) => {
    vi.stubEnv(envKey, blank);
    window.__ARGUSLOG_CONFIG__ = { [runtimeKey]: blank };

    expect((await loadEnv())[envKey]).toBe(defaultValue);
  });

  it('ignores a run-time value that is not a string', async () => {
    vi.stubEnv(envKey, BUILD_VALUE);
    window.__ARGUSLOG_CONFIG__ = { [runtimeKey]: 42 as unknown as string };

    expect((await loadEnv())[envKey]).toBe(BUILD_VALUE);
  });

  it('takes the build-time value where there is no window', async () => {
    vi.stubEnv(envKey, BUILD_VALUE);
    vi.stubGlobal('window', undefined);

    expect((await loadEnv())[envKey]).toBe(BUILD_VALUE);
  });
});

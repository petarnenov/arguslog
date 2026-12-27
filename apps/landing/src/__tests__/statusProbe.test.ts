import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const ENDPOINTS = [
  {
    id: 'api',
    runtimeKey: 'statusApiUrl',
    publicUrl: 'https://api.arguslog.org/actuator/health',
  },
  {
    id: 'ingest',
    runtimeKey: 'statusIngestUrl',
    publicUrl: 'https://ingest.arguslog.org/actuator/health',
  },
  { id: 'mcp', runtimeKey: 'statusMcpUrl', publicUrl: 'https://mcp.arguslog.org/healthz' },
  { id: 'web', runtimeKey: 'statusWebUrl', publicUrl: 'https://app.arguslog.org/healthz' },
  {
    id: 'landing',
    runtimeKey: 'statusLandingUrl',
    publicUrl: 'https://www.arguslog.org/healthz',
  },
] as const;

const RAW_TRANSPORT_TEXT = 'connect ECONNREFUSED db-01.internal.example:15432';
const RAW_FRAGMENTS = ['connect', 'ECONNREFUSED', 'db-01', 'internal.example', '15432'];

const SERVICE = {
  id: 'api',
  name: 'API',
  description: 'probe target',
  url: 'https://status.example.test/health',
};

async function loadHealthChecks() {
  vi.resetModules();
  return import('../lib/healthChecks');
}

describe('status probe', () => {
  beforeEach(() => {
    for (const { runtimeKey } of ENDPOINTS) {
      const envKey = `VITE_${runtimeKey.replace(/[A-Z]/g, '_$&').toUpperCase()}`;
      vi.stubEnv(envKey, undefined);
    }
  });
  afterEach(() => {
    delete window.__ARGUSLOG_CONFIG__;
    vi.unstubAllEnvs();
    vi.unstubAllGlobals();
  });

  it.each(ENDPOINTS)(
    'probes the run-time URL for $id and leaves the other public URLs',
    async ({ id, runtimeKey }) => {
      const override = `https://${id}.example.test/health`;
      window.__ARGUSLOG_CONFIG__ = { [runtimeKey]: override };
      const fetchMock = vi.fn().mockResolvedValue(new Response(null, { status: 200 }));
      vi.stubGlobal('fetch', fetchMock);

      const { probeAll } = await loadHealthChecks();
      await probeAll();

      expect(fetchMock.mock.calls.map(([url]) => url)).toEqual(
        ENDPOINTS.map((endpoint) => (endpoint.id === id ? override : endpoint.publicUrl)),
      );
    },
  );

  it('keeps the five public URLs when nothing is configured', async () => {
    const { SERVICES } = await loadHealthChecks();

    expect(SERVICES.map(({ id, url }) => ({ id, url }))).toEqual(
      ENDPOINTS.map(({ id, publicUrl }) => ({ id, url: publicUrl })),
    );
  });

  it.each([
    ['an Error', new TypeError(RAW_TRANSPORT_TEXT)],
    ['a bare string', RAW_TRANSPORT_TEXT],
  ])('reports only "Unreachable" when fetch rejects with %s', async (_kind, rejection) => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(rejection));
    const { probeService } = await loadHealthChecks();

    const result = await probeService(SERVICE);

    expect(result).toMatchObject({ status: 'down', latencyMs: null, error: 'Unreachable' });
    const stored = JSON.stringify(result);
    for (const fragment of RAW_FRAGMENTS) expect(stored).not.toContain(fragment);
  });

  it.each([404, 503])('reports "HTTP %i" for that non-2xx answer', async (status) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(RAW_TRANSPORT_TEXT, { status })));
    const { probeService } = await loadHealthChecks();

    const result = await probeService(SERVICE);

    expect(result).toMatchObject({ status: 'down', error: `HTTP ${status}` });
  });
});

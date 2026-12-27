/**
 * HTTP-layer security tests for {@code createApp}. Covers the defense-in-depth
 * mitigations added on top of the per-request PAT auth model: no {@code X-Powered-By} leak and
 * the per-PAT rate limiter. {@code /healthz} must stay exempt from the limiter so the
 * platform's health probes don't churn the service.
 */
import type { Server as HttpServer } from 'node:http';
import type { AddressInfo } from 'node:net';

import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { createApp, resolvePort } from '../http.js';

function listen(): Promise<{ server: HttpServer; url: string }> {
  return new Promise((resolve) => {
    const app = createApp();
    const server = app.listen(0, () => {
      const port = (server.address() as AddressInfo).port;
      resolve({ server, url: `http://127.0.0.1:${port}` });
    });
  });
}

function close(server: HttpServer): Promise<void> {
  return new Promise((resolve) => server.close(() => resolve()));
}

describe('resolvePort', () => {
  it('defaults to the local MCP port', () => {
    expect(resolvePort(undefined)).toBe(8090);
  });

  it('uses the configured port', () => {
    expect(resolvePort('9191')).toBe(9191);
  });
});

const ENV_KEYS = ['MCP_RATE_LIMIT_PER_MINUTE'] as const;

describe('createApp — security middleware', () => {
  const originalEnv: Record<string, string | undefined> = {};
  beforeEach(() => {
    for (const k of ENV_KEYS) originalEnv[k] = process.env[k];
  });
  afterEach(() => {
    for (const k of ENV_KEYS) {
      if (originalEnv[k] === undefined) delete process.env[k];
      else process.env[k] = originalEnv[k];
    }
  });

  it('does not advertise the implementation in response headers', async () => {
    const { server, url } = await listen();
    try {
      const res = await fetch(`${url}/healthz`);
      expect(res.headers.get('x-powered-by')).toBeNull();
    } finally {
      await close(server);
    }
  });

  it('sets helmet default security headers on responses', async () => {
    const { server, url } = await listen();
    try {
      const res = await fetch(`${url}/healthz`);
      // helmet's most distinctive defaults — exact values can drift across major versions,
      // so we only assert presence.
      expect(res.headers.get('x-content-type-options')).toBe('nosniff');
      expect(res.headers.get('strict-transport-security')).toBeTruthy();
    } finally {
      await close(server);
    }
  });

  it('GET / returns a self-describing landing payload instead of Express default 404', async () => {
    const { server, url } = await listen();
    try {
      const res = await fetch(`${url}/`);
      expect(res.status).toBe(200);
      const body = (await res.json()) as {
        service: string;
        version: string;
        endpoints: { mcp: { path: string }; health: { path: string } };
        links: Record<string, string>;
      };
      expect(body.service).toBe('@arguslog/mcp-server');
      expect(body.endpoints.mcp.path).toBe('/mcp');
      expect(body.endpoints.health.path).toBe('/healthz');
      expect(body.links).toEqual({
        documentation:
          'https://github.com/petarnenov/arguslog/blob/main/packages/mcp-server/README.md',
        dashboard: 'http://localhost:5173',
        repository: 'https://github.com/petarnenov/arguslog',
      });
      // Same CORS stance as /healthz — public, no auth, identical body for everyone.
      expect(res.headers.get('access-control-allow-origin')).toBe('*');
    } finally {
      await close(server);
    }
  });

  it('serves tools/list on /mcp without a PAT', async () => {
    const { server, url } = await listen();
    try {
      const res = await fetch(`${url}/mcp`, {
        method: 'POST',
        headers: {
          'content-type': 'application/json',
          accept: 'application/json, text/event-stream',
        },
        body: JSON.stringify({ jsonrpc: '2.0', method: 'tools/list', id: 1 }),
      });
      expect(res.status).toBe(200);
    } finally {
      await close(server);
    }
  });

  it('rate-limits /mcp after the configured threshold', async () => {
    process.env.MCP_RATE_LIMIT_PER_MINUTE = '3';
    const { server, url } = await listen();
    try {
      const body = JSON.stringify({ jsonrpc: '2.0', method: 'tools/list', id: 1 });
      const headers = {
        'content-type': 'application/json',
        accept: 'application/json, text/event-stream',
        authorization: 'Bearer arglog_pat_ratelimit_test_token',
      };
      // First 3 should pass.
      for (let i = 0; i < 3; i++) {
        const res = await fetch(`${url}/mcp`, { method: 'POST', headers, body });
        expect(res.status).toBe(200);
        // Drain the body so the connection is released back to the pool — without this the
        // next request waits on the keep-alive socket and starts looking like a hang.
        await res.text();
      }
      // 4th should hit the limiter.
      const res = await fetch(`${url}/mcp`, { method: 'POST', headers, body });
      expect(res.status).toBe(429);
      const limitBody = (await res.json()) as { error: { message: string } };
      expect(limitBody.error.message).toMatch(/rate limit/i);
    } finally {
      await close(server);
    }
  });

  it('rate-limiter keys per-PAT, not per-IP — two PATs share the same loopback', async () => {
    process.env.MCP_RATE_LIMIT_PER_MINUTE = '2';
    const { server, url } = await listen();
    try {
      const body = JSON.stringify({ jsonrpc: '2.0', method: 'tools/list', id: 1 });
      const mk = (pat: string) => ({
        'content-type': 'application/json',
        accept: 'application/json, text/event-stream',
        authorization: `Bearer ${pat}`,
      });

      // Burn PAT-A's budget.
      for (let i = 0; i < 2; i++) {
        const r = await fetch(`${url}/mcp`, {
          method: 'POST',
          headers: mk('arglog_pat_AAA'),
          body,
        });
        expect(r.status).toBe(200);
        await r.text();
      }
      const blocked = await fetch(`${url}/mcp`, {
        method: 'POST',
        headers: mk('arglog_pat_AAA'),
        body,
      });
      expect(blocked.status).toBe(429);
      await blocked.text();

      // PAT-B still has full budget — proves the key isn't shared by client IP.
      const fresh = await fetch(`${url}/mcp`, {
        method: 'POST',
        headers: mk('arglog_pat_BBB'),
        body,
      });
      expect(fresh.status).toBe(200);
    } finally {
      await close(server);
    }
  });

  it('healthz is exempt from rate limiting', async () => {
    process.env.MCP_RATE_LIMIT_PER_MINUTE = '2';
    const { server, url } = await listen();
    try {
      // Hammer healthz past the rate-limit threshold — should still all return 200.
      for (let i = 0; i < 5; i++) {
        const res = await fetch(`${url}/healthz`);
        expect(res.status).toBe(200);
      }
    } finally {
      await close(server);
    }
  });

  it('prompts/list returns the 4 Arguslog workflows over HTTP (no PAT required)', async () => {
    const { server, url } = await listen();
    try {
      const res = await fetch(`${url}/mcp`, {
        method: 'POST',
        headers: {
          'content-type': 'application/json',
          accept: 'application/json, text/event-stream',
        },
        body: JSON.stringify({ jsonrpc: '2.0', method: 'prompts/list', id: 1 }),
      });
      expect(res.status).toBe(200);
      // SSE-formatted body — parse the data: payload to grab the JSON-RPC result.
      const text = await res.text();
      const json = text
        .split('\n')
        .filter((l) => l.startsWith('data:'))
        .map((l) => JSON.parse(l.slice(5).trim()))[0] as {
        result: { prompts: { name: string }[] };
      };
      const names = json.result.prompts.map((p) => p.name);
      expect(names).toEqual([
        'arguslog_triage_loop',
        'arguslog_release_postmortem',
        'arguslog_regression_check',
        'arguslog_investigate_issue',
      ]);
    } finally {
      await close(server);
    }
  });

  it('prompts/get renders a workflow body over HTTP', async () => {
    const { server, url } = await listen();
    try {
      const res = await fetch(`${url}/mcp`, {
        method: 'POST',
        headers: {
          'content-type': 'application/json',
          accept: 'application/json, text/event-stream',
        },
        body: JSON.stringify({
          jsonrpc: '2.0',
          method: 'prompts/get',
          params: {
            name: 'arguslog_triage_loop',
            arguments: { projectId: '42', batchSize: '5' },
          },
          id: 2,
        }),
      });
      expect(res.status).toBe(200);
      const text = await res.text();
      const json = text
        .split('\n')
        .filter((l) => l.startsWith('data:'))
        .map((l) => JSON.parse(l.slice(5).trim()))[0] as {
        result: { messages: { content: { type: string; text: string } }[] };
      };
      const body = json.result.messages[0]!.content.text;
      expect(body).toContain('project 42');
      expect(body).toContain('"limit": 5');
      expect(body).toContain('triage_issue');
    } finally {
      await close(server);
    }
  });
});

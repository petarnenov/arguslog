#!/usr/bin/env node
/**
 * HTTP entry point for {@code @arguslog/mcp-server}. Lets the same MCP tool catalog be served
 * from one shared server instead of every user installing the npm package locally. Per-request
 * PAT auth means that server handles any number of users — each one sends their own Bearer
 * token, the server uses it to fan out to the Arguslog API on their behalf.
 *
 * <p>Speaks MCP Streamable HTTP (the post-1.0 transport): one POST endpoint accepting JSON-RPC
 * requests, optionally upgrading to SSE for server-initiated messages. We run in
 * <i>stateless</i> mode (no session ids) — every tool call is independent, no need for
 * persistent SSE streams.
 *
 * <p>Auth: client sends {@code Authorization: Bearer arglog_pat_<rest>} on every request. We
 * mint a fresh {@link ArguslogClient} per request so leakage between requests is structurally
 * impossible. Missing / empty bearer is NOT rejected at the HTTP layer — that would trigger
 * OAuth-discovery in gateways like Smithery / Glama (they read {@code WWW-Authenticate: Bearer}
 * as an OAuth challenge instead of forwarding the user's PAT). Instead we surface an MCP-level
 * error from {@code tools/call}; metadata methods like {@code initialize} and
 * {@code tools/list} work unauthenticated so discovery probes succeed.
 *
 * <p>Defense in depth: {@link helmet} for default secure response headers and
 * {@link rateLimit per-PAT rate limiting} so a leaked or abusive PAT can't exhaust the process.
 *
 * <p>Health: {@code GET /healthz} returns 200 OK for the platform's health probes. It is
 * intentionally excluded from rate limiting. Everything else under {@code /} returns 404.
 */
import crypto from 'node:crypto';

import { Server } from '@modelcontextprotocol/sdk/server/index.js';
import { StreamableHTTPServerTransport } from '@modelcontextprotocol/sdk/server/streamableHttp.js';
import {
  CallToolRequestSchema,
  GetPromptRequestSchema,
  ListPromptsRequestSchema,
  ListToolsRequestSchema,
} from '@modelcontextprotocol/sdk/types.js';
import express, {
  type Application,
  type Request,
  type RequestHandler,
  type Response,
} from 'express';
import rateLimit from 'express-rate-limit';
import helmet from 'helmet';

import { ArguslogApiError, ArguslogClient, DEFAULT_API_URL } from './client.js';
import { PACKAGE_NAME, PACKAGE_VERSION } from './generated/version.js';
import { getMcpPrompt, listMcpPrompts } from './prompts.js';
import { buildToolResult, executeTool, listMcpTools } from './tools.js';

const DEFAULT_PORT = 8090;
const ARGUSLOG_API_URL = process.env.ARGUSLOG_API_URL ?? DEFAULT_API_URL;
const REPOSITORY_URL = 'https://github.com/petarnenov/arguslog';
const DASHBOARD_URL = 'http://localhost:5173';

function extractPat(req: Request): string | null {
  const header = req.header('authorization') ?? req.header('Authorization');
  if (!header) return null;
  const trimmed = header.trim();
  // Accept both "Bearer arglog_pat_..." (RFC 6750 standard) and raw "arglog_pat_..."
  // The latter shape is what Smithery's gateway forwards when the user enters their PAT
  // into the connection config — Smithery doesn't auto-prefix with "Bearer ".
  const bearerMatch = /^Bearer\s+(.+)$/i.exec(trimmed);
  if (bearerMatch) {
    const tok = bearerMatch[1]?.trim();
    return tok && tok.length > 0 ? tok : null;
  }
  // Raw PAT — must look like one (starts with "arglog_pat_") so we don't accept random junk.
  if (trimmed.startsWith('arglog_pat_')) return trimmed;
  return null;
}

/** Hash a PAT into a stable, non-reversible key for the rate-limit store. We never want the
 * raw token to live in an in-memory map even briefly — sha256(prefix) is plenty for a counter
 * key. */
function patRateKey(pat: string): string {
  return 'pat:' + crypto.createHash('sha256').update(pat).digest('hex').slice(0, 16);
}

/** Builds a one-shot MCP {@link Server} bound to the request's PAT (or null when the
 * caller is a discovery probe with no auth — only initialize / tools/list / etc work in
 * that case; tools/call returns a friendly error pointing at the dashboard).
 */
function makeServer(client: ArguslogClient | null): Server {
  const server = new Server(
    { name: PACKAGE_NAME, version: PACKAGE_VERSION },
    // See index.ts for rationale — both registries are static, so listChanged is explicitly
    // false. Prompts capability ships the "Read · Eval · Triage · Loop" workflows.
    { capabilities: { tools: { listChanged: false }, prompts: { listChanged: false } } },
  );

  // Static tool catalog — no API call, always works regardless of auth. This is what
  // Smithery / Glama / other gateways probe with on first connection.
  server.setRequestHandler(ListToolsRequestSchema, async () => ({ tools: listMcpTools() }));

  // Static workflow catalog — same auth-free guarantee. Prompts don't make API calls; the
  // agent reads the body and calls tools itself (with the PAT it already had).
  server.setRequestHandler(ListPromptsRequestSchema, async () => ({ prompts: listMcpPrompts() }));

  server.setRequestHandler(GetPromptRequestSchema, async (req) =>
    getMcpPrompt(req.params.name, (req.params.arguments ?? {}) as Record<string, string>),
  );

  server.setRequestHandler(CallToolRequestSchema, async (req) => {
    if (!client) {
      return {
        isError: true,
        content: [
          {
            type: 'text',
            text:
              'Authentication required. Configure ARGUSLOG_PAT (Authorization: Bearer ' +
              'arglog_pat_<rest>) on your MCP client — generate one from the Arguslog ' +
              'dashboard → Personal access tokens.',
          },
        ],
      };
    }
    const { name, arguments: args } = req.params;
    try {
      const result = await executeTool(client, name, (args ?? {}) as Record<string, unknown>);
      return buildToolResult(name, result);
    } catch (err) {
      if (err instanceof ArguslogApiError) {
        return {
          isError: true,
          content: [
            {
              type: 'text',
              text:
                `Arguslog API error ${err.status} on ${err.url}\n` +
                (err.problem ? JSON.stringify(err.problem, null, 2) : err.message),
            },
          ],
        };
      }
      const message = err instanceof Error ? err.message : String(err);
      return { isError: true, content: [{ type: 'text', text: message }] };
    }
  });

  return server;
}

async function handleMcpRequest(req: Request, res: Response): Promise<void> {
  // We DON'T reject requests with missing Bearer at the HTTP layer — that triggers
  // OAuth-discovery in MCP gateways like Smithery (they see the WWW-Authenticate
  // header and try to negotiate OAuth instead of forwarding the user's PAT).
  // Instead: build a null client when no PAT is present; tools/list still works
  // (static catalog), tools/call fails with a clear in-band MCP error.
  const pat = extractPat(req);
  const client = pat ? new ArguslogClient({ baseUrl: ARGUSLOG_API_URL, pat }) : null;

  // Stateless transport — sessionIdGenerator undefined → no session ids, every request
  // stands alone. We rebuild the Server per request so the PAT scope is the request's
  // lifetime, not the process's.
  const transport = new StreamableHTTPServerTransport({ sessionIdGenerator: undefined });
  const server = makeServer(client);

  // Wire up cleanup on response end so listeners don't pile up on a long-lived process.
  res.on('close', () => {
    transport.close().catch(() => {});
    server.close().catch(() => {});
  });

  await server.connect(transport);
  await transport.handleRequest(req, res, req.body);
}

/** Per-PAT (or per-IP when no PAT) rate limiter. Default 120 req/min; tunable via env so we
 * can dial it without a rebuild. Healthz is NOT routed through this — it's mounted
 * before the limiter binds. */
function makeRateLimiter(): RequestHandler {
  const perMinute = Number(process.env.MCP_RATE_LIMIT_PER_MINUTE ?? 120);
  return rateLimit({
    windowMs: 60_000,
    limit: perMinute,
    standardHeaders: 'draft-7',
    legacyHeaders: false,
    keyGenerator: (req) => {
      const pat = extractPat(req);
      if (pat) return patRateKey(pat);
      return `ip:${req.ip ?? 'unknown'}`;
    },
    handler: (_req, res) => {
      res.status(429).json({
        jsonrpc: '2.0',
        error: {
          code: -32000,
          message: 'Rate limit exceeded. Try again in a minute.',
        },
        id: null,
      });
    },
  });
}

/** Build the Express app. Exported so tests can drive it without a live listen(). */
export function createApp(): Application {
  const app = express();

  // Don't advertise the implementation — minor info leak, free to plug.
  app.disable('x-powered-by');

  // A proxy such as the cluster ingress terminates TLS one hop in front of us and writes
  // X-Forwarded-For. Trust exactly one proxy so req.ip resolves to the real client and the
  // rate limiter doesn't bucket all traffic under the proxy's IP.
  app.set('trust proxy', 1);

  // Secure default response headers (HSTS, X-Content-Type-Options, X-DNS-Prefetch-Control, …).
  // We're a JSON API, so the CSP default of `default-src 'self'` doesn't gate any real
  // browser content — leaving it on is harmless and pleases scanners.
  app.use(helmet());

  app.use(express.json({ limit: '1mb' }));

  // Healthz stays out of rate limiting so that a misconfigured limiter cannot break uptime
  // reporting.
  //
  // Access-Control-Allow-Origin is wide-open by design: the response body is identical for
  // every caller (uptime + version), there's no auth state, and the landing status page
  // needs to read it cross-origin from the browser to surface health.
  app.get('/healthz', (_req, res) => {
    res.setHeader('Access-Control-Allow-Origin', '*');
    res.status(200).json({ ok: true, service: PACKAGE_NAME, version: PACKAGE_VERSION });
  });

  // Friendly landing payload for anyone who opens the bare host in a browser or scanner.
  // Replaces Express's default "Cannot GET /" 404 with a self-describing JSON document
  // pointing at the MCP endpoint, healthcheck, docs and dashboard. No auth, no rate limit —
  // identical for every caller, same access stance as /healthz.
  app.get('/', (_req, res) => {
    res.setHeader('Access-Control-Allow-Origin', '*');
    res.status(200).json({
      service: PACKAGE_NAME,
      version: PACKAGE_VERSION,
      description:
        'Arguslog MCP server — Model Context Protocol bridge for AI agents. POST JSON-RPC to /mcp with Authorization: Bearer arglog_pat_<rest>.',
      endpoints: {
        mcp: { method: 'POST', path: '/mcp', auth: 'Authorization: Bearer arglog_pat_<rest>' },
        health: { method: 'GET', path: '/healthz', auth: 'none' },
      },
      links: {
        documentation: `${REPOSITORY_URL}/blob/main/packages/mcp-server/README.md`,
        dashboard: DASHBOARD_URL,
        repository: REPOSITORY_URL,
      },
    });
  });

  const rateLimiter = makeRateLimiter();

  app.post('/mcp', rateLimiter, (req, res) => {
    handleMcpRequest(req, res).catch((err) => {
      process.stderr.write(`[${PACKAGE_NAME}] handler error: ${err}\n`);
      if (!res.headersSent) {
        res.status(500).json({
          jsonrpc: '2.0',
          error: { code: -32603, message: 'Internal server error' },
          id: null,
        });
      }
    });
  });

  // Streamable HTTP also defines GET /mcp for resumable SSE streams. We're stateless so we
  // refuse — clients fall back to single-shot POST which is what we support.
  app.get('/mcp', rateLimiter, (_req, res) => {
    res.status(405).json({
      jsonrpc: '2.0',
      error: {
        code: -32000,
        message: 'GET /mcp is not supported. This server runs in stateless mode — POST only.',
      },
      id: null,
    });
  });

  return app;
}

export function resolvePort(configuredPort: string | undefined): number {
  return Number(configuredPort ?? DEFAULT_PORT);
}

function main(): void {
  const app = createApp();
  const port = resolvePort(process.env.PORT);

  app.listen(port, () => {
    process.stderr.write(
      `[${PACKAGE_NAME}] HTTP listening on :${port}, upstream = ${ARGUSLOG_API_URL}\n`,
    );
  });
}

// ESM `import.meta.url` check: only run main when this file is the process entry point so
// `import { createApp } from './http.js'` in tests doesn't accidentally start a listener.
const isEntryPoint = (() => {
  if (typeof process.argv[1] !== 'string') return false;
  try {
    const entryUrl = new URL(`file://${process.argv[1]}`).href;
    return import.meta.url === entryUrl;
  } catch {
    return false;
  }
})();

if (isEntryPoint) {
  main();
}

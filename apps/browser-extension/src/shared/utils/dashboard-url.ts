/**
 * Derives the dashboard base URL + builds deep links into individual entities.
 *
 * Locally the two services share a host and differ by port:
 *
 *   MCP endpoint    http://localhost:8090/mcp
 *   Dashboard       http://localhost:5173
 *
 * An operator's own address either splits the services by subdomain (`mcp.` and `app.`)
 * or puts both behind one origin. The derivation rule is:
 *
 *   1. Strip the trailing `/mcp` if present (mirror of `endpointBase` in mcp-transport).
 *   2. On a loopback host with the local MCP port, swap it for the dashboard port.
 *   3. If the host starts with `mcp.`, swap it for `app.`.
 *   4. Otherwise, return the trimmed base verbatim.
 *
 * The path builders all assume the canonical dashboard route shape:
 *   /orgs/{slug}/projects/{id}                       — project home
 *   /orgs/{slug}/projects/{id}/issues/{id}           — issue detail
 *   /orgs/{slug}/projects/{id}/releases/{version}    — release detail
 *
 * Versions are operator-typed strings, so we URL-encode them at build time — a release
 * tagged `feat/v1` would otherwise collide with the path separator.
 */

const LOOPBACK_HOSTNAMES = new Set(['localhost', '127.0.0.1']);
const LOCAL_MCP_PORT = '8090';
const LOCAL_DASHBOARD_PORT = '5173';

export function getDashboardBaseUrl(mcpEndpoint: string): string {
  const trimmed = mcpEndpoint.endsWith('/mcp') ? mcpEndpoint.slice(0, -'/mcp'.length) : mcpEndpoint;
  try {
    const url = new URL(trimmed);
    if (LOOPBACK_HOSTNAMES.has(url.hostname) && url.port === LOCAL_MCP_PORT) {
      url.port = LOCAL_DASHBOARD_PORT;
      return url.origin;
    }
    if (url.host.startsWith('mcp.')) {
      url.host = 'app.' + url.host.slice('mcp.'.length);
      return url.toString().replace(/\/$/, ''); // URL serialization adds a trailing '/'
    }
  } catch {
    // Bad input — fall through to the verbatim return so the caller still gets *something*.
  }
  return trimmed;
}

export function buildProjectUrl(base: string, orgSlug: string, projectId: number): string {
  return `${base}/orgs/${encodeURIComponent(orgSlug)}/projects/${projectId}`;
}

export function buildIssueUrl(
  base: string,
  orgSlug: string,
  projectId: number,
  issueId: number,
): string {
  return `${buildProjectUrl(base, orgSlug, projectId)}/issues/${issueId}`;
}

export function buildReleaseUrl(
  base: string,
  orgSlug: string,
  projectId: number,
  version: string,
): string {
  return `${buildProjectUrl(base, orgSlug, projectId)}/releases/${encodeURIComponent(version)}`;
}

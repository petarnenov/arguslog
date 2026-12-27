import { describe, expect, it } from 'vitest';

import { DEFAULT_MCP_ENDPOINT } from '../../src/shared/constants/local-addresses';
import {
  buildIssueUrl,
  buildProjectUrl,
  buildReleaseUrl,
  getDashboardBaseUrl,
} from '../../src/shared/utils/dashboard-url';

describe('getDashboardBaseUrl', () => {
  it('maps the default local MCP endpoint to the local dashboard', () => {
    expect(getDashboardBaseUrl(DEFAULT_MCP_ENDPOINT)).toBe('http://localhost:5173');
    expect(getDashboardBaseUrl('http://localhost:8090')).toBe('http://localhost:5173');
    expect(getDashboardBaseUrl('http://127.0.0.1:8090/mcp')).toBe('http://127.0.0.1:5173');
  });

  it('keeps the MCP port of an own address outside the loopback host', () => {
    expect(getDashboardBaseUrl('https://my-instance.com:8090/mcp')).toBe(
      'https://my-instance.com:8090',
    );
  });

  it('swaps mcp. → app. on an own domain split by subdomain', () => {
    expect(getDashboardBaseUrl('https://mcp.example.com/mcp')).toBe('https://app.example.com');
  });

  it('strips /mcp from self-hosted single-host endpoints', () => {
    expect(getDashboardBaseUrl('https://my-instance.com/mcp')).toBe('https://my-instance.com');
  });

  it('preserves any other localhost port', () => {
    expect(getDashboardBaseUrl('http://localhost:8081/mcp')).toBe('http://localhost:8081');
  });

  it('leaves endpoints already lacking /mcp untouched (beyond the host swap)', () => {
    expect(getDashboardBaseUrl('https://mcp.example.com')).toBe('https://app.example.com');
    expect(getDashboardBaseUrl('https://my-instance.com')).toBe('https://my-instance.com');
  });

  it('falls back gracefully on malformed input', () => {
    // Not a real URL; helper shouldn't throw. Returns the trimmed input verbatim.
    expect(getDashboardBaseUrl('not-a-url/mcp')).toBe('not-a-url');
  });
});

describe('builders', () => {
  const base = 'http://localhost:5173';

  it('buildProjectUrl', () => {
    expect(buildProjectUrl(base, 'acme', 42)).toBe('http://localhost:5173/orgs/acme/projects/42');
  });

  it('buildIssueUrl', () => {
    expect(buildIssueUrl(base, 'acme', 42, 7)).toBe(
      'http://localhost:5173/orgs/acme/projects/42/issues/7',
    );
  });

  it('buildReleaseUrl URL-encodes versions with reserved chars', () => {
    expect(buildReleaseUrl(base, 'acme', 42, 'v1.2.3')).toBe(
      'http://localhost:5173/orgs/acme/projects/42/releases/v1.2.3',
    );
    expect(buildReleaseUrl(base, 'acme', 42, 'feat/v1')).toBe(
      'http://localhost:5173/orgs/acme/projects/42/releases/feat%2Fv1',
    );
  });

  it('URL-encodes orgSlug too (paranoia — slugs are normally safe)', () => {
    expect(buildProjectUrl(base, 'with space', 42)).toBe(
      'http://localhost:5173/orgs/with%20space/projects/42',
    );
  });
});

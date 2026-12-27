import { render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import '../i18n';
import { LandingPage } from '../pages/LandingPage';
import { Providers } from '../providers';

const originalFetch = globalThis.fetch;

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function renderLanding() {
  return render(
    <Providers>
      <LandingPage />
    </Providers>,
  );
}

describe('LandingPage', () => {
  beforeEach(() => {
    globalThis.fetch = originalFetch;
  });
  afterEach(() => {
    globalThis.fetch = originalFetch;
  });

  it('renders the hero CTAs', () => {
    globalThis.fetch = vi.fn(async () => jsonResponse([])) as typeof fetch;
    renderLanding();

    // Hero copy.
    expect(screen.getByText(/Less Dashboard, More Dialogue/i)).toBeInTheDocument();
    // The header and the hero carry the same CTA — both must lead to the local dashboard.
    const getStartedLinks = screen.getAllByRole('link', { name: 'Get started' });
    expect(getStartedLinks).toHaveLength(2);
    for (const link of getStartedLinks) {
      expect(link).toHaveAttribute('href', 'http://localhost:5173/onboarding');
    }
  });

  it('renders the platforms catalog when the api returns data', async () => {
    globalThis.fetch = vi.fn(async (input) => {
      const url = typeof input === 'string' ? input : (input as Request).url;
      if (url.endsWith('/api/v1/platforms')) {
        return jsonResponse([
          {
            slug: 'javascript',
            name: 'JavaScript / Browser',
            sdkPackage: '@arguslog/sdk-browser',
            sdkVersion: '1.0.0',
          },
          {
            slug: 'react-native',
            name: 'React Native',
            sdkPackage: '@arguslog/sdk-react-native',
            sdkVersion: '1.0.0',
          },
        ]);
      }
      return jsonResponse([]);
    }) as typeof fetch;

    renderLanding();

    await waitFor(() => {
      // Per-slug testid `landing-platform-card-<slug>` — same renders, one assert
      // per card. The previous shared `platform-card` testid was renamed for
      // E2E selector specificity (so a Playwright run can target a specific SDK
      // without indexing into a list).
      expect(screen.getByTestId('landing-platform-card-javascript')).toBeInTheDocument();
      expect(screen.getByTestId('landing-platform-card-react-native')).toBeInTheDocument();
    });
    expect(screen.getByText('JavaScript / Browser')).toBeInTheDocument();
    expect(screen.getByText('React Native')).toBeInTheDocument();
  });

  it('links the Micronaut card to the Java SDK README', async () => {
    globalThis.fetch = vi.fn(async () =>
      jsonResponse([
        {
          slug: 'java-micronaut',
          name: 'Java / Micronaut',
          sdkPackage: 'org.arguslog:java-sdk-micronaut',
          sdkVersion: '3.0.0',
        },
      ]),
    ) as typeof fetch;
    renderLanding();

    expect(await screen.findByTestId('landing-platform-card-java-micronaut')).toHaveAttribute(
      'href',
      'https://github.com/petarnenov/arguslog/blob/main/java-sdk/README.md',
    );
  });

  it('shows an MCP config that calls the local API', () => {
    globalThis.fetch = vi.fn(async () => jsonResponse([])) as typeof fetch;
    renderLanding();

    expect(screen.getByText(/"ARGUSLOG_API_URL": "http:\/\/localhost:8081"/)).toBeInTheDocument();
  });

  it('does not render a pricing section (OSS conversion removed paid plans)', () => {
    globalThis.fetch = vi.fn(async () => jsonResponse([])) as typeof fetch;
    renderLanding();
    expect(screen.queryByTestId('pricing-tier-free')).toBeNull();
    expect(screen.queryByTestId('pricing-tier-enterprise')).toBeNull();
  });

  it('renders the Web3 add-on highlight card', () => {
    globalThis.fetch = vi.fn(async () => jsonResponse([])) as typeof fetch;
    renderLanding();
    const card = screen.getByTestId('web3-addon-card');
    expect(card).toBeInTheDocument();
    expect(card).toHaveTextContent('@arguslog/sdk-web3');
  });

  it('falls back gracefully when the platforms api fails', async () => {
    globalThis.fetch = vi.fn(async () => jsonResponse({ title: 'boom' }, 500)) as typeof fetch;

    renderLanding();

    // Providers config has retry: 1 with exponential backoff, so the error state takes ~1s+
    // to settle. Bump waitFor's default timeout so we don't race the retry.
    await waitFor(
      () => {
        expect(screen.getByText(/Visit the GitHub repo for the SDK list/i)).toBeInTheDocument();
      },
      { timeout: 5000 },
    );
  });
});

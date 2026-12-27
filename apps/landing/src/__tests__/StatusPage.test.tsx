import { cleanup, render, screen, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import '../i18n';
import { StatusPage } from '../pages/StatusPage';
import { Providers } from '../providers';

const SERVICE_IDS = ['api', 'ingest', 'mcp', 'web', 'landing'];
const RAW_TRANSPORT_TEXT = 'connect ECONNREFUSED db-01.internal.example:15432';
const RAW_FRAGMENTS = ['ECONNREFUSED', 'db-01', 'internal.example', '15432', 'TypeError'];

function renderStatusPage() {
  return render(
    <Providers>
      <StatusPage />
    </Providers>,
  );
}

async function findTile(id: string) {
  return screen.findByTestId(`status-service-${id}`);
}

describe('StatusPage probe failures', () => {
  afterEach(() => {
    cleanup();
    vi.unstubAllGlobals();
  });

  it('shows "Unreachable" and none of the transport text when fetch rejects', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError(RAW_TRANSPORT_TEXT)));

    renderStatusPage();

    for (const id of SERVICE_IDS) {
      expect(within(await findTile(id)).getByText('Unreachable')).toBeInTheDocument();
    }
    for (const fragment of RAW_FRAGMENTS) {
      expect(document.body.innerHTML).not.toContain(fragment);
    }
  });

  it('shows the HTTP status of a non-2xx answer', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(null, { status: 503 })));

    renderStatusPage();

    for (const id of SERVICE_IDS) {
      expect(within(await findTile(id)).getByText('HTTP 503')).toBeInTheDocument();
    }
  });
});

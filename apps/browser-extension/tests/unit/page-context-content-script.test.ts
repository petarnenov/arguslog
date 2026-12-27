import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import browser from 'webextension-polyfill';

vi.mock('webextension-polyfill', () => ({
  default: { runtime: { sendMessage: vi.fn() } },
}));

async function loadContentScript() {
  const { default: contentScript } = await import('../../src/entrypoints/arguslog.content');
  return contentScript as unknown as { matches: string[]; main: () => void };
}

describe('dashboard content script', () => {
  beforeEach(() => {
    vi.stubGlobal('defineContentScript', (definition: unknown) => definition);
    vi.mocked(browser.runtime.sendMessage).mockReset();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    window.history.replaceState(null, '', '/');
  });

  it('runs only on the local dashboard', async () => {
    const { matches } = await loadContentScript();

    expect(matches).toEqual(['http://localhost:5173/*']);
  });

  it('publishes the project and issue of the open dashboard page', async () => {
    window.history.replaceState(null, '', '/orgs/acme/projects/42/issues/7');

    (await loadContentScript()).main();

    expect(browser.runtime.sendMessage).toHaveBeenCalledWith({
      type: 'page-context/publish',
      payload: expect.objectContaining({ orgSlug: 'acme', projectId: 42, issueId: 7 }),
    });
  });

  it('publishes nothing outside a project page', async () => {
    window.history.replaceState(null, '', '/settings');

    (await loadContentScript()).main();

    expect(browser.runtime.sendMessage).not.toHaveBeenCalled();
  });
});

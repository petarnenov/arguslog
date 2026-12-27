import { render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';

function ThrowOnRender(): never {
  throw new Error('Unexpected failure');
}

beforeEach(() => {
  vi.stubEnv('VITE_DOGFOOD_DSN', '');
  vi.spyOn(console, 'error').mockImplementation(() => {});
});

afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllEnvs();
});

it('renders the fallback of the real error boundary when the SDK is not initialized', async () => {
  const { AppProviders } = await import('../../src/app/providers/AppProviders');

  render(
    <AppProviders>
      <ThrowOnRender />
    </AppProviders>,
  );

  expect(screen.getByText('Something went wrong.')).toBeInTheDocument();
});

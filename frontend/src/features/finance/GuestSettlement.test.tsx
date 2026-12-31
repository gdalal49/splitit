import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { setupWorker } from 'msw/browser';
import { afterAll, afterEach, beforeAll, expect, test } from 'vitest';
import { GuestSettlement } from './GuestSettlement';

const worker = setupWorker();

beforeAll(async () => { await worker.start(); });
afterEach(() => {
  cleanup();
  worker.resetHandlers();
  history.replaceState(null, '', '/');
});
afterAll(() => { worker.stop(); });

test('previews and confirms a valid guest settlement link', async () => {
  const token = 'z'.repeat(43);
  history.replaceState(null, '', `/guest-settlement#token=${token}`);
  let accepted: boolean | undefined;
  worker.use(
    http.post('/api/v1/guest-settlements/preview', () =>
      HttpResponse.json({ payerName: 'Maya', amountMinor: '25000', minorUnits: 2, currency: 'INR', reversal: false })),
    http.post('/api/v1/guest-settlements/decision', async ({ request }) => {
      const body = await request.json() as { accept: boolean; token: string };
      expect(body.token).toBe(token);
      accepted = body.accept;
      return new HttpResponse(null, { status: 204 });
    }),
  );

  render(
    <QueryClientProvider client={new QueryClient()}>
      <GuestSettlement />
    </QueryClientProvider>,
  );

  expect(await screen.findByText('Maya paid INR 250.00.')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: 'Confirm receipt' }));
  expect(await screen.findByText('Your confirmation was recorded.')).toBeTruthy();
  expect(accepted).toBe(true);
});

test('shows unavailable notice for an invalid guest settlement token', async () => {
  history.replaceState(null, '', '/guest-settlement#token=short');
  render(
    <QueryClientProvider client={new QueryClient()}>
      <GuestSettlement />
    </QueryClientProvider>,
  );
  expect((await screen.findByRole('alert')).textContent).toBe('This link is unavailable.');
});

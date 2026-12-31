import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { setupWorker } from 'msw/browser';
import { afterAll, afterEach, beforeAll, expect, test } from 'vitest';
import { ExchangeReview, useExchangeReview } from './ExchangeReview';

const worker = setupWorker(
  http.get('/api/v1/session/csrf', () => HttpResponse.json({ token: 'fixture-csrf' })),
);

beforeAll(async () => { await worker.start(); });
afterEach(() => { cleanup(); worker.resetHandlers(); });
afterAll(() => { worker.stop(); });

function Harness() {
  const state = useExchangeReview({
    groupId: 'group-1',
    baseCurrency: 'INR',
    originalCurrency: 'USD',
    amount: '1000',
    date: '2026-01-10',
  });
  return <ExchangeReview state={state} baseCurrency="INR" digits={2} />;
}

test('switches conversion methods via segmented buttons and reviews a custom rate quote', async () => {
  let received: unknown;
  worker.use(
    http.post('/api/v1/groups/group-1/exchange-quotes', async ({ request }) => {
      received = await request.json();
      return HttpResponse.json({
        id: 'quote-1',
        originalCurrency: 'USD',
        baseCurrency: 'INR',
        originalAmountMinor: '1000',
        baseAmountMinor: '85000',
        method: 'CUSTOM',
        rate: '85',
        cached: false,
        expiresAt: new Date(Date.now() + 60_000).toISOString(),
      });
    }),
  );

  render(
    <QueryClientProvider client={new QueryClient()}>
      <Harness />
    </QueryClientProvider>,
  );

  fireEvent.click(screen.getByRole('button', { name: 'Custom rate' }));
  fireEvent.change(screen.getByLabelText('Base currency per 1 foreign unit'), { target: { value: '85' } });
  fireEvent.click(screen.getByRole('button', { name: 'Review conversion' }));

  expect(await screen.findByText(/Reviewed amount INR 850\.00/)).toBeTruthy();
  expect(received).toEqual({
    originalCurrency: 'USD',
    transactionDate: '2026-01-10',
    originalAmountMinor: '1000',
    method: 'CUSTOM',
    customRate: '85',
  });
});

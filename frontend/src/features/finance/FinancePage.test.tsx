import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { setupWorker } from 'msw/browser';
import { MemoryRouter, Route, Routes } from 'react-router';
import { afterAll, afterEach, beforeAll, expect, test } from 'vitest';
import type { SettlementView } from '../../shared/api/generated/types.gen';
import { FinancePage } from './FinancePage';

const group = '/api/v1/groups/fixture';
const worker = setupWorker(
  http.get('/api/v1/session/csrf', () => HttpResponse.json({ token: 'fixture-csrf' })),
  http.get('/api/v1/expense-currencies', () => HttpResponse.json([{ code: 'INR', minorUnits: 2 }])),
);

beforeAll(async () => { await worker.start(); });
afterEach(() => { cleanup(); worker.resetHandlers(); });
afterAll(() => { worker.stop(); });

test('refreshes a recipient balance only after the server confirms a partial receipt', async () => {
  let confirmed = false;
  let decisions = 0;
  worker.use(
    http.get(group, () => HttpResponse.json({ group: { name: 'Weekend trip', baseCurrency: 'INR' }, participants: [] })),
    http.get(group + '/balances', () => {
      const amount = confirmed ? '6000' : '10000';
      const debt = { payerId: 'a', recipientId: 'b', amountMinor: amount };
      return HttpResponse.json({
        currency: 'INR', writable: true, admin: false, simplified: true, viewerId: 'b',
        net: [
          { participantId: 'a', name: 'Alice', amountMinor: '-' + amount, active: true, guest: false },
          { participantId: 'b', name: 'Ben', amountMinor: amount, active: true, guest: false },
        ],
        original: [debt], suggestions: [debt],
      });
    }),
    http.get(group + '/settlements', () => {
      const payment: SettlementView = {
        id: 'payment', payerId: 'a', recipientId: 'b', payerName: 'Alice', recipientName: 'Ben',
        currency: 'INR', amountMinor: '4000', baseCurrency: 'INR', baseAmountMinor: '4000',
        state: confirmed ? 'CONFIRMED' : 'PENDING', resolutionSource: null,
        paidOn: '2026-01-10', method: 'Bank transfer', suggested: false, selfConfirmed: false,
        canConfirm: !confirmed, canReject: !confirmed, canWithdraw: false, canIssueLink: false,
        canRequestReversal: confirmed, reversals: [],
      };
      return HttpResponse.json([payment]);
    }),
    http.post(group + '/settlements/payment/decision', async ({ request }) => {
      expect(request.headers.get('X-CSRF-TOKEN')).toBe('fixture-csrf');
      expect(await request.json()).toEqual({ decision: 'CONFIRM' });
      decisions++;
      confirmed = true;
      return HttpResponse.json({});
    }),
  );

  render(<QueryClientProvider client={new QueryClient()}><MemoryRouter initialEntries={['/groups/fixture/balances']}>
    <Routes><Route path="/groups/:groupId/balances" element={<FinancePage accountId="account-b" kind="group" />} /></Routes>
  </MemoryRouter></QueryClientProvider>);

  await screen.findByText('INR −100.00');
  const entry = await screen.findByRole('button', { name: 'Record receipt from Alice' });
  fireEvent.click(entry);
  const form = await screen.findByRole('form', { name: 'Save acknowledged receipt' });
  expect(form.textContent).toContain('Weekend trip');
  expect(form.textContent).toContain('PayerAlice');
  expect(form.textContent).toContain('RecipientBen');
  expect(form.textContent).toContain('Original debt');
  expect(screen.queryByRole('button', { name: 'Suggestions' })).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: 'Cancel' }));
  expect(decisions).toBe(0);
  expect(screen.queryByRole('button', { name: 'Withdraw report' })).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: /^Confirm receipt/ }));
  await screen.findByText('INR −60.00');
  expect(await screen.findByRole('button', { name: /^Request full reversal/ })).toBeTruthy();
  expect(screen.queryByRole('button', { name: /^Confirm receipt/ })).toBeNull();
  expect(decisions).toBe(1);
});

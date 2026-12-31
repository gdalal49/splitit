import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { setupWorker } from 'msw/browser';
import { MemoryRouter } from 'react-router';
import { afterAll, afterEach, beforeAll, expect, test } from 'vitest';
import { Dashboard } from './Dashboard';

const worker = setupWorker();

beforeAll(async () => { await worker.start(); });
afterEach(() => { cleanup(); worker.resetHandlers(); });
afterAll(() => { worker.stop(); });

test('loads home from a single dashboard endpoint and opens the ledger picker', async () => {
  const requests: string[] = [];
  worker.use(
    http.get('/api/v1/dashboard', ({ request }) => {
      requests.push(new URL(request.url).pathname);
      return HttpResponse.json({
        overview: [
          { currency: 'INR', minorUnits: 2, owedByYouMinor: '0', owedToYouMinor: '10000', netMinor: '10000' },
          { currency: 'USD', minorUnits: 2, owedByYouMinor: '2500', owedToYouMinor: '0', netMinor: '-2500' },
        ],
        pendingInvitations: 2,
        pendingFriendRequests: 1,
        pendingPayments: [
          {
            contextKind: 'GROUP', contextId: 'g1', contextName: 'Goa trip', paymentId: 'p1',
            payerName: 'Ben', recipientName: 'Alice', amountMinor: '4000', currency: 'INR', minorUnits: 2,
            state: 'PENDING', canConfirm: true, needsReversalDecision: false,
          },
          {
            contextKind: 'DIRECT', contextId: 'f1', contextName: 'Carol', paymentId: 'p2',
            payerName: 'Alice', recipientName: 'Carol', amountMinor: '500', currency: 'USD', minorUnits: 2,
            state: 'CONFIRMED', canConfirm: false, needsReversalDecision: true,
          },
        ],
        recentExpenses: [
          {
            contextKind: 'GROUP', contextId: 'g1', contextName: 'Goa trip', expenseId: 'e1',
            description: 'Beach dinner', date: '2026-01-15', amountMinor: '10000', currency: 'INR', minorUnits: 2,
          },
        ],
        expenseTargets: [
          { kind: 'GROUP', id: 'g1', name: 'Goa trip', currency: 'INR' },
          { kind: 'DIRECT', id: 'f1', name: 'Carol', currency: 'USD' },
        ],
      });
    }),
  );

  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter>
        <Dashboard accountId="account-a" />
      </MemoryRouter>
    </QueryClientProvider>,
  );

  await screen.findByText('Beach dinner');
  expect(screen.getAllByText('INR 100.00').length).toBeGreaterThanOrEqual(2);
  expect(screen.getByText('USD -25.00')).toBeTruthy();
  expect(screen.getByText('2 group invitations')).toBeTruthy();
  expect(screen.getByText('1 friend request')).toBeTruthy();
  expect(screen.getByText('Ben reported a payment INR 40.00')).toBeTruthy();
  expect(screen.getByText('Carol · Reversal needs review')).toBeTruthy();
  expect(screen.getByText('Beach dinner')).toBeTruthy();
  expect(requests).toEqual(['/api/v1/dashboard']);

  fireEvent.click(screen.getByRole('button', { name: 'Add expense' }));
  const dialog = await screen.findByRole('dialog', { name: 'Choose a ledger' });
  expect(dialog.textContent).toContain('Goa trip');
  expect(dialog.textContent).toContain('Carol');
});

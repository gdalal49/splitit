import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { setupWorker } from 'msw/browser';
import { MemoryRouter, Route, Routes } from 'react-router';
import { afterAll, afterEach, beforeAll, expect, test } from 'vitest';
import { GroupsPage } from './GroupsPage';

const worker = setupWorker(
  http.get('/api/v1/session/csrf', () => HttpResponse.json({ token: 'fixture-csrf' })),
);

beforeAll(async () => { await worker.start(); });
afterEach(() => { cleanup(); worker.resetHandlers(); });
afterAll(() => { worker.stop(); });

test('searches groups and creates a new group from the modal with searchable currency', async () => {
  const created: unknown[] = [];
  const groups = ['Goa', 'Flat 4B', 'Ladakh', 'Tokyo', 'Office lunch', 'Ski trip'].map((name, i) => ({
    id: `g-${i}`, name, baseCurrency: 'INR', archived: false, role: 'ADMIN', memberCount: 2,
    netAmountMinor: '0', minorUnits: 2, settlementStatus: 'SETTLED',
  }));
  worker.use(
    http.get('/api/v1/groups', () => HttpResponse.json(groups)),
    http.post('/api/v1/groups', async ({ request }) => {
      const body = await request.json();
      created.push(body);
      return HttpResponse.json({ id: 'new-g', name: 'Paris', baseCurrency: 'EUR', archived: false, role: 'ADMIN' }, { status: 201 });
    }),
  );

  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={['/groups']}>
        <Routes>
          <Route path="/groups" element={<GroupsPage accountId="account-a" defaultCurrency="INR" />} />
          <Route path="/groups/:groupId" element={<p>Opened new group</p>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );

  const search = await screen.findByRole('searchbox', { name: 'Search groups' });
  fireEvent.change(search, { target: { value: 'tokyo' } });
  expect(screen.getByText('Tokyo')).toBeTruthy();
  expect(screen.queryByText('Goa')).toBeNull();

  fireEvent.click(screen.getByRole('button', { name: 'New group' }));
  const dialog = within(await screen.findByRole('dialog'));
  fireEvent.change(dialog.getByLabelText('Group name'), { target: { value: 'Paris' } });

  const currency = dialog.getByRole('combobox', { name: 'Base currency' });
  fireEvent.focus(currency);
  fireEvent.change(currency, { target: { value: 'euro' } });
  fireEvent.click(await dialog.findByRole('option', { name: /EUR/ }));

  fireEvent.click(dialog.getByRole('button', { name: 'Create group' }));
  expect(await screen.findByText('Opened new group')).toBeTruthy();
  expect(created).toEqual([{ name: 'Paris', baseCurrency: 'EUR' }]);
});

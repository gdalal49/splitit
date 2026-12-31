import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { setupWorker } from 'msw/browser';
import { MemoryRouter } from 'react-router';
import { afterAll, afterEach, beforeAll, expect, test } from 'vitest';
import { ActivityPage, NotificationsPage, PreferencesPage } from './ActivityPages';

const worker = setupWorker(
  http.get('/api/v1/session/csrf', () => HttpResponse.json({ token: 'fixture-csrf' })),
);

beforeAll(async () => { await worker.start(); });
afterEach(() => { cleanup(); worker.resetHandlers(); });
afterAll(() => { worker.stop(); });

test('groups activity by date and filters entries by kind', async () => {
  const now = new Date().toISOString();
  worker.use(
    http.get('/api/v1/activity', () => HttpResponse.json({
      items: [
        {
          id: '1', occurredAt: now, kind: 'EXPENSE', action: 'EXPENSE_CREATED',
          actorName: 'Asha', contextName: 'Goa', subjectName: 'Lunch',
          selfConfirmed: false, path: '/groups/g/expenses/e1',
        },
        {
          id: '2', occurredAt: now, kind: 'GROUP', action: 'GROUP_CREATED',
          actorName: 'Asha', contextName: 'Goa',
          selfConfirmed: false, path: '/groups/g',
        },
      ],
    })),
  );

  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter>
        <ActivityPage accountId="account-a" timeZone="Asia/Kolkata" />
      </MemoryRouter>
    </QueryClientProvider>,
  );

  expect(await screen.findByText('Today')).toBeTruthy();
  expect(screen.getByRole('link', { name: /Added an expense/ })).toBeTruthy();
  expect(screen.getByRole('link', { name: /Created the group/ })).toBeTruthy();

  fireEvent.click(screen.getByRole('button', { name: /Expenses/ }));
  expect(screen.getByRole('link', { name: /Added an expense/ })).toBeTruthy();
  expect(screen.queryByRole('link', { name: /Created the group/ })).toBeNull();

  fireEvent.click(screen.getByRole('button', { name: /Payments/ }));
  expect(screen.getByText('No activity matches this filter.')).toBeTruthy();
});

test('filters unread notifications and updates preferences with toast feedback', async () => {
  const now = new Date().toISOString();
  let prefs = { expenses: true, payments: true, membership: false };
  worker.use(
    http.get('/api/v1/notifications', () => HttpResponse.json({
      unreadCount: 1,
      items: [
        {
          read: false,
          activity: {
            id: 'n1', occurredAt: now, kind: 'EXPENSE', action: 'EXPENSE_CREATED',
            actorName: 'Ben', contextName: 'Flat', subjectName: 'Rent',
            selfConfirmed: false, path: '/groups/g/expenses/e1',
          },
        },
        {
          read: true,
          activity: {
            id: 'n2', occurredAt: now, kind: 'GROUP', action: 'MEMBER_JOINED',
            actorName: 'Maya', contextName: 'Flat',
            selfConfirmed: false, path: '/groups/g',
          },
        },
      ],
    })),
    http.get('/api/v1/notification-preferences', () => HttpResponse.json({
      preferences: prefs,
      deviceSubscribed: false,
    })),
    http.put('/api/v1/notification-preferences', async ({ request }) => {
      prefs = await request.json() as typeof prefs;
      return HttpResponse.json({ preferences: prefs, deviceSubscribed: false });
    }),
  );

  const client = new QueryClient();
  const { unmount } = render(
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <NotificationsPage accountId="account-a" timeZone="Asia/Kolkata" />
      </MemoryRouter>
    </QueryClientProvider>,
  );

  await screen.findByRole('link', { name: /Added an expense/ });
  expect(screen.getByRole('link', { name: /Joined the group/ })).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: /Unread/ }));
  expect(screen.getByRole('link', { name: /Added an expense/ })).toBeTruthy();
  expect(screen.queryByRole('link', { name: /Joined the group/ })).toBeNull();
  unmount();

  render(
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <PreferencesPage accountId="account-a" />
      </MemoryRouter>
    </QueryClientProvider>,
  );

  const membershipToggle = await screen.findByRole('checkbox', { name: 'Membership changes' });
  fireEvent.click(membershipToggle);
  expect(await screen.findByText('Notification preferences updated.')).toBeTruthy();
  expect(prefs.membership).toBe(true);
});

import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { App } from './App';

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  history.replaceState(null, '', '/');
});

function mockAnonymous() {
  vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(new Response(null, { status: 401 }))));
}

test('opens an offline screen and checks the session again after reconnection', async () => {
  let connected = true;
  vi.spyOn(navigator, 'onLine', 'get').mockImplementation(() => connected);
  mockAnonymous();
  render(<App />);
  const signInButtons = await screen.findAllByRole('button', { name: 'Sign in' });
  fireEvent.click(signInButtons[0]!);
  await screen.findByRole('link', { name: 'Sign in with Google' });

  connected = false;
  fireEvent(window, new Event('offline'));
  expect(screen.getByRole('heading', { name: 'You’re offline' })).toBeTruthy();
  expect(screen.queryByRole('link', { name: 'Sign in with Google' })).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
  expect(screen.getByText('Still offline. Check your connection and try again.')).toBeTruthy();

  connected = true;
  fireEvent(window, new Event('online'));
  await screen.findByRole('heading', { name: 'Shared expenses, settled with clarity.' });
  expect(screen.queryByRole('heading', { name: 'You’re offline' })).toBeNull();
});

test('rechecks a guest payment link after reconnecting and waits for an explicit decision', async () => {
  const token = 'x'.repeat(43);
  const requests: unknown[] = [];
  history.replaceState(null, '', `/guest-settlement#token=${token}`);
  let connected = true;
  vi.spyOn(navigator, 'onLine', 'get').mockImplementation(() => connected);
  vi.stubGlobal('fetch', vi.fn(async (resource: RequestInfo | URL) => {
    const request = new Request(resource);
    if (new URL(request.url).pathname === '/api/v1/guest-settlements/preview') {
      requests.push(await request.json());
      return Response.json({ payerName: 'Alex', amountMinor: '4200', minorUnits: 2, currency: 'INR', reversal: false });
    }
    if (new URL(request.url).pathname === '/actuator/health') return Response.json({ status: 'UP' });
    throw new Error('Unexpected request');
  }));
  render(<App />);
  await screen.findByRole('button', { name: 'Confirm receipt' });
  expect(location.hash).toBe('');

  connected = false;
  fireEvent(window, new Event('offline'));
  expect(screen.queryByText('Alex paid INR 42.00.')).toBeNull();

  connected = true;
  fireEvent(window, new Event('online'));
  await screen.findByRole('button', { name: 'Confirm receipt' });
  expect(requests).toEqual([{ token }, { token }]);
});

test('rechecks an invitation claim for the same account after reconnecting', async () => {
  const token = 'y'.repeat(43);
  const previews: unknown[] = [];
  history.replaceState(null, '', `/invitations#claim=${token}`);
  let connected = true;
  vi.spyOn(navigator, 'onLine', 'get').mockImplementation(() => connected);
  vi.stubGlobal('fetch', vi.fn(async (resource: RequestInfo | URL) => {
    const request = new Request(resource);
    switch (new URL(request.url).pathname) {
      case '/actuator/health': return Response.json({ status: 'UP' });
      case '/api/v1/me': return Response.json({ id: 'guest-account', displayName: 'Alex', username: 'alex' });
      case '/api/v1/session/csrf': return Response.json({ token: 'test-csrf' });
      case '/api/v1/invitations': return Response.json([]);
      case '/api/v1/notifications': return Response.json({ items: [], unreadCount: 0 });
      case '/api/v1/guest-claims/preview':
        previews.push(await request.json());
        return Response.json({ groupName: 'Weekend', inviterName: 'Mina' });
      default: throw new Error('Unexpected request');
    }
  }));
  render(<App />);
  await screen.findByRole('button', { name: 'Accept guest claim' });
  expect(location.hash).toBe('');

  connected = false;
  fireEvent(window, new Event('offline'));
  expect(screen.queryByText('Weekend · Invited by Mina')).toBeNull();
  connected = true;
  fireEvent(window, new Event('online'));

  await screen.findByRole('button', { name: 'Accept guest claim' });
  expect(previews).toEqual([{ token }, { token }]);
});

test('restores an expense draft only after reconnecting to the same account', async () => {
  history.replaceState(null, '', '/groups/fixture/expenses/new');
  let connected = true;
  let accountId = 'account-one';
  vi.spyOn(navigator, 'onLine', 'get').mockImplementation(() => connected);
  vi.stubGlobal('fetch', vi.fn((resource: RequestInfo | URL) => {
    const request = new Request(resource);
    switch (new URL(request.url).pathname) {
      case '/actuator/health': return Promise.resolve(Response.json({ status: 'UP' }));
      case '/api/v1/me': return Promise.resolve(Response.json({ id: accountId, displayName: 'Alex', username: 'alex' }));
      case '/api/v1/notifications': return Promise.resolve(Response.json({ items: [], unreadCount: 0 }));
      case '/api/v1/groups/fixture': return Promise.resolve(Response.json({
        group: { name: 'Weekend', baseCurrency: 'INR', archived: false },
        participants: [{ id: 'participant', displayName: 'Alex', active: true }],
      }));
      case '/api/v1/expense-currencies': return Promise.resolve(Response.json([{ code: 'INR', minorUnits: 2 }]));
      case '/api/v1/expense-categories': return Promise.resolve(Response.json([{ code: 'GENERAL', label: 'General' }]));
      default: return Promise.reject(new Error('Unexpected request'));
    }
  }));
  render(<App />);
  fireEvent.change(await screen.findByLabelText('Description'), { target: { value: 'Private draft' } });

  connected = false;
  fireEvent(window, new Event('offline'));
  expect(screen.queryByLabelText('Description')).toBeNull();
  connected = true;
  fireEvent(window, new Event('online'));
  expect((await screen.findByLabelText<HTMLInputElement>('Description')).value).toBe('Private draft');

  connected = false;
  fireEvent(window, new Event('offline'));
  accountId = 'account-two';
  connected = true;
  fireEvent(window, new Event('online'));
  expect((await screen.findByLabelText<HTMLInputElement>('Description')).value).toBe('');
});

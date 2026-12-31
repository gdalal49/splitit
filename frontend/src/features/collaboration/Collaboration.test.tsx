import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { setupWorker } from 'msw/browser';
import type { ReactNode } from 'react';
import { MemoryRouter, Route, Routes } from 'react-router';
import { afterAll, afterEach, beforeAll, expect, test } from 'vitest';
import { FriendsPage } from './FriendsPage';
import { GroupDetailPage } from './GroupsPage';
import { InvitationsPage } from './InvitationsPage';

const person = { id: 'account-b', displayName: 'Second Traveler', username: 'TravelerB' };
const worker = setupWorker(
  http.get('/api/v1/session/csrf', () => HttpResponse.json({ token: 'fixture-csrf' })),
  http.get('/api/v1/friends', () => HttpResponse.json({ friends: [], requests: [] })),
  http.get('/api/v1/direct-contexts', () => HttpResponse.json([])),
  http.get('/api/v1/invitations', () => HttpResponse.json([])),
);

beforeAll(async () => { await worker.start(); });
afterEach(() => { cleanup(); worker.resetHandlers(); });
afterAll(() => { worker.stop(); });

function show(page: ReactNode, path = '/') {
  render(<QueryClientProvider client={new QueryClient()}><MemoryRouter initialEntries={[path]}>{page}</MemoryRouter></QueryClientProvider>);
}

test('sends only the matched account ID and refreshes the request list', async () => {
  let sent = false;
  worker.use(
    http.post('/api/v1/discovery', async ({ request }) => {
      expect(await request.json()).toEqual({ by: 'USERNAME', value: 'TravelerB' });
      expect(request.headers.get('X-CSRF-TOKEN')).toEqual('fixture-csrf');
      return HttpResponse.json({ match: person });
    }),
    http.post('/api/v1/friend-requests', async ({ request }) => {
      expect(await request.json()).toEqual({ accountId: person.id });
      sent = true;
      return new HttpResponse(null, { status: 204 });
    }),
    http.get('/api/v1/friends', () => HttpResponse.json({ friends: [], requests: sent ? [{ id: 'request', person, incoming: false }] : [] })),
  );
  show(<FriendsPage accountId="account-a" />);
  expect(screen.queryByLabelText('Exact username')).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: 'Find a friend' }));
  fireEvent.change(screen.getByLabelText('Exact username'), { target: { value: 'TravelerB' } });
  fireEvent.click(screen.getByRole('button', { name: 'Find account' }));
  fireEvent.click(await screen.findByRole('button', { name: 'Send friend request' }));
  expect(await screen.findByText('Friend request sent.')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: 'Close friend search' }));
  expect(await screen.findByText('Sent')).toBeTruthy();
});

test('does not render group actions when the server denies the detail request', async () => {
  worker.use(http.get('/api/v1/groups/:groupId', () => HttpResponse.json({
    type: 'urn:expense-sharing:problem:not-found', status: 404, title: 'Not Found', detail: 'This item is unavailable.',
  }, { status: 404, headers: { 'Content-Type': 'application/problem+json' } })));
  show(<Routes><Route path="/groups/:groupId" element={<GroupDetailPage accountId="account-a" />} /></Routes>, '/groups/other');
  expect((await screen.findByRole('alert')).textContent).toBe('This item is unavailable.');
  expect(screen.queryByRole('button', { name: 'Add guest' })).toBeNull();
});

test('previews an email claim and sends acceptance only after the user acts', async () => {
  const token = 'x'.repeat(43);
  let accepted = false;
  worker.use(
    http.post('/api/v1/guest-claims/preview', () => accepted
      ? new HttpResponse(null, { status: 404 })
      : HttpResponse.json({ groupName: 'Weekend', inviterName: 'First Traveler' })),
    http.post('/api/v1/guest-claims/accept', async ({ request }) => {
      expect(await request.json()).toEqual({ token });
      accepted = true;
      return new HttpResponse(null, { status: 204 });
    }),
  );
  show(<InvitationsPage accountId="account-b" claimToken={token} dismissClaim={() => undefined} />);
  expect(await screen.findByText('Weekend · Invited by First Traveler')).toBeTruthy();
  expect(accepted).toBe(false);
  fireEvent.click(screen.getByRole('button', { name: 'Accept guest claim' }));
  expect(await screen.findByText('Guest claim accepted. Open Groups to view it.')).toBeTruthy();
});

test('removes a friend after confirmation and refreshes the friends list', async () => {
  let removed = false;
  worker.use(
    http.get('/api/v1/friends', () => HttpResponse.json({ friends: removed ? [] : [person], requests: [] })),
    http.delete(`/api/v1/friends/${person.id}`, ({ request }) => {
      expect(request.headers.get('X-CSRF-TOKEN')).toBe('fixture-csrf');
      removed = true;
      return new HttpResponse(null, { status: 204 });
    }),
  );
  show(<FriendsPage accountId="account-a" />);
  fireEvent.click(await screen.findByRole('button', { name: `Remove friend ${person.displayName}` }));
  expect(removed).toBe(false);
  fireEvent.click(screen.getByRole('button', { name: 'Remove friend' }));
  expect(await screen.findByText(`Removed ${person.displayName} from friends.`)).toBeTruthy();
  expect(removed).toBe(true);
});

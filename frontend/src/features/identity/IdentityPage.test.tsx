import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { setupWorker } from 'msw/browser';
import { afterAll, afterEach, beforeAll, expect, test } from 'vitest';
import type { Profile, ProfileUpdate } from '../../shared/api/generated/types.gen';
import { IdentityPage } from './IdentityPage';

const me = '/api/v1/me';
const csrf = '/api/v1/session/csrf';
const profile: Profile = {
  id: '4684b754-34dd-402e-8f61-f0ce4439f90e',
  displayName: 'Google Name',
  username: 'existing',
  defaultCurrency: null,
  timeZone: null,
};

const worker = setupWorker(
  http.get(me, () => HttpResponse.json(profile)),
  http.get('/api/v1/me/auth-methods', () => HttpResponse.json({
    hasPassword: false,
    email: null,
    emailVerified: false,
    googleLinked: true,
    googleEmail: 'google.name@example.test',
  })),
  http.get(csrf, () => HttpResponse.json({ token: 'fixture-csrf' })),
  http.get('/api/v1/notifications', () => HttpResponse.json({ items: [], unreadCount: 0 })),
);

beforeAll(async () => {
  await worker.start();
});

afterEach(() => {
  cleanup();
  worker.resetHandlers();
  history.replaceState(null, '', '/');
});

afterAll(() => worker.stop());

function showIdentity() {
  history.replaceState(null, '', '/profile');
  render(
    <QueryClientProvider client={new QueryClient()}>
      <IdentityPage />
    </QueryClientProvider>,
  );
}

test('shows the landing page and opens Google sign-in from the Sign in button', async () => {
  worker.use(http.get(me, () => new HttpResponse(null, { status: 401 })));
  showIdentity();

  expect(await screen.findByRole('heading', { name: 'Shared expenses, settled with clarity.' })).toBeTruthy();
  expect(screen.queryByRole('link', { name: 'Sign in with Google' })).toBeNull();

  // Interactive hero preview toggles split method.
  fireEvent.click(screen.getByRole('button', { name: 'Exact' }));
  expect(screen.getByText('INR 900.00')).toBeTruthy();

  fireEvent.click(screen.getAllByRole('button', { name: 'Sign in' })[0]!);
  const link = await screen.findByRole('link', { name: 'Sign in with Google' });
  expect(link.getAttribute('href')).toBe('/oauth2/authorization/google');
  expect(screen.queryByRole('heading', { name: 'Profile' })).toBeNull();
});

test('saves the edited profile with the session CSRF token', async () => {
  const replies: ProfileUpdate[] = [];
  worker.use(http.patch(me, async ({ request }) => {
    if (request.headers.get('X-CSRF-TOKEN') !== 'fixture-csrf') return new HttpResponse(null, { status: 403 });
    const update = await request.json() as ProfileUpdate;
    replies.push(update);
    return HttpResponse.json({ ...profile, ...update });
  }));
  showIdentity();

  const edit = await screen.findByRole('link', { name: /Edit profile/ });
  expect(screen.queryByLabelText('Display name')).toBeNull();
  fireEvent.click(edit);
  fireEvent.change(await screen.findByLabelText('Display name'), { target: { value: 'Edited Name' } });
  fireEvent.change(screen.getByLabelText('Username'), { target: { value: 'Alex' } });
  fireEvent.change(screen.getByLabelText('Default currency'), { target: { value: 'inr' } });
  fireEvent.change(screen.getByLabelText('Time zone'), { target: { value: 'Asia/Kolkata' } });
  fireEvent.click(screen.getByRole('button', { name: 'Save profile' }));

  expect(await screen.findByText('Profile saved.')).toBeTruthy();
  expect(screen.getByRole('heading', { name: /Profile & settings/ })).toBeTruthy();
  expect(location.pathname).toBe('/profile');
  expect(replies).toEqual([{
    displayName: 'Edited Name', username: 'Alex', defaultCurrency: 'INR', timeZone: 'Asia/Kolkata',
  }]);
});

test('announces a username conflict and keeps the draft available', async () => {
  worker.use(http.patch(me, () => HttpResponse.json({
    type: 'urn:expense-sharing:problem:username-taken', title: 'Conflict', status: 409,
    detail: 'That username is already in use.',
  }, { status: 409, headers: { 'Content-Type': 'application/problem+json' } })));
  showIdentity();

  fireEvent.click(await screen.findByRole('link', { name: /Edit profile/ }));
  fireEvent.change(await screen.findByLabelText('Username'), { target: { value: 'Alex' } });
  fireEvent.click(screen.getByRole('button', { name: 'Save profile' }));

  expect((await screen.findByRole('alert')).textContent).toBe('That username is already in use.');
  expect((screen.getByLabelText('Username') as HTMLInputElement).value).toBe('Alex');
});

test('offers only current-device sign-out and clears the profile', async () => {
  const path = '/api/v1/session/logout';
  worker.use(http.post(path, ({ request }) => new HttpResponse(null, {
    status: request.headers.get('X-CSRF-TOKEN') === 'fixture-csrf' ? 204 : 403,
  })));
  showIdentity();

  const signOut = await screen.findByRole('button', { name: 'Sign out' });
  expect(screen.getAllByRole('button', { name: /sign out/i })).toHaveLength(1);
  fireEvent.click(signOut);

  expect(await screen.findByRole('heading', { name: 'Shared expenses, settled with clarity.' })).toBeTruthy();
  expect(location.pathname).toBe('/');
  expect(screen.queryByRole('heading', { name: 'Profile' })).toBeNull();
});


test('shows an unread payment notice, marks it read and links to the payment', async () => {
  const id = '9d9f7754-76f0-4914-bf32-db3609c684f7';
  const payment = '/groups/4684b754-34dd-402e-8f61-f0ce4439f90e/balances?payment=ba08e279-0e29-4e08-9f65-946028e8adcb';
  let read = false;
  worker.use(
    http.get('/api/v1/notifications', () => HttpResponse.json({
      unreadCount: read ? 0 : 1,
      items: [{ read, activity: { id, occurredAt: '2026-01-10T13:15:00Z', kind: 'PAYMENT',
        action: 'PAYMENT_RECORDED', actorName: 'Payer', contextName: 'Weekend trip',
        selfConfirmed: false, source: 'PAYER', path: payment } }],
    })),
    http.put(`/api/v1/notifications/${id}/read`, ({ request }) => {
      if (request.headers.get('X-CSRF-TOKEN') !== 'fixture-csrf') return new HttpResponse(null, { status: 403 });
      read = true;
      return new HttpResponse(null, { status: 204 });
    }),
  );
  showIdentity();
  fireEvent.click(await screen.findByText('Inbox', { selector: 'summary' }));
  fireEvent.click(await screen.findByRole('link', { name: 'Notifications (1 unread)' }));
  expect((await screen.findByRole('link', { name: 'Reported a payment' })).getAttribute('href')).toBe(payment);
  fireEvent.click(screen.getByRole('button', { name: /^Mark as read/ }));
  await waitFor(() => expect(screen.queryByRole('button', { name: /^Mark as read/ })).toBeNull());
  fireEvent.click(screen.getByText('Inbox', { selector: 'summary' }));
  await screen.findByRole('link', { name: /^Notifications$/ });
});

test('requires setup for a new account and opens the workspace after saving', async () => {
  worker.use(http.get(me, () => HttpResponse.json({ ...profile, username: null })),
    http.patch(me, async ({ request }) => HttpResponse.json({ ...profile, ...await request.json() as ProfileUpdate })));
  showIdentity();
  expect(await screen.findByRole('button', { name: 'Finish setup' })).toBeTruthy();
  expect(screen.queryByRole('navigation', { name: 'Main' })).toBeNull();
  fireEvent.change(screen.getByLabelText('Username'), { target: { value: 'new_user' } });
  fireEvent.change(screen.getByLabelText('Default currency'), { target: { value: 'INR' } });
  fireEvent.change(screen.getByLabelText('Time zone'), { target: { value: 'Asia/Kolkata' } });
  fireEvent.click(screen.getByRole('radio', { name: 'Frog' }));
  fireEvent.click(screen.getByRole('button', { name: 'Finish setup' }));
  expect((await screen.findByRole('link', { name: 'Account and settings' })).textContent).toBe('🐸');
  localStorage.removeItem(`splitit-avatar:${profile.id}`);
});

test('allows registering with email and password and opens setup', async () => {
  const received: unknown[] = [];
  worker.use(
    http.get(me, () => new HttpResponse(null, { status: 401 })),
    http.post('/api/v1/auth/register', async ({ request }) => {
      if (request.headers.get('X-CSRF-TOKEN') !== 'fixture-csrf') return new HttpResponse(null, { status: 403 });
      received.push(await request.json());
      return HttpResponse.json({
        id: profile.id, displayName: 'Dummy User', username: null, defaultCurrency: null, timeZone: null,
      }, { status: 201 });
    }),
  );
  showIdentity();

  fireEvent.click(await screen.findByRole('button', { name: 'Get started' }));
  const dialog = within(await screen.findByRole('dialog'));
  expect(await dialog.findByRole('tab', { name: 'Create account', selected: true })).toBeTruthy();
  fireEvent.change(dialog.getByLabelText('Display name'), { target: { value: 'Dummy User' } });
  fireEvent.change(dialog.getByLabelText('Email'), { target: { value: 'dummy@example.com' } });
  fireEvent.change(dialog.getByLabelText(/Password/), { target: { value: 'safe-pass-123' } });
  fireEvent.click(dialog.getByRole('button', { name: 'Create account' }));

  expect(await screen.findByRole('button', { name: 'Finish setup' })).toBeTruthy();
  expect(received).toEqual([{ displayName: 'Dummy User', email: 'dummy@example.com', password: 'safe-pass-123' }]);
});

test('shows invalid credentials without triggering session-expired banner', async () => {
  worker.use(
    http.get(me, () => new HttpResponse(null, { status: 401 })),
    http.post('/api/v1/auth/login', () => HttpResponse.json({
      type: 'urn:expense-sharing:problem:invalid-credentials',
      title: 'Unauthorized',
      status: 401,
      detail: 'Invalid email or password.',
    }, { status: 401, headers: { 'Content-Type': 'application/problem+json' } })),
  );
  showIdentity();

  fireEvent.click((await screen.findAllByRole('button', { name: 'Sign in' }))[0]!);
  const dialog = within(await screen.findByRole('dialog'));
  fireEvent.change(dialog.getByLabelText('Email'), { target: { value: 'dummy@example.com' } });
  fireEvent.change(dialog.getByLabelText('Password'), { target: { value: 'wrong-pass' } });
  fireEvent.click(dialog.getByRole('button', { name: 'Sign in' }));

  expect((await dialog.findByRole('alert')).textContent).toBe('Invalid email or password.');
  expect(screen.queryByText('Your session ended. Sign in to continue.')).toBeNull();
});

test('auto-detects currency and time zone on setup and lets the user search to change them', async () => {
  const saved: ProfileUpdate[] = [];
  worker.use(
    http.get(me, () => HttpResponse.json({ ...profile, username: null, defaultCurrency: null, timeZone: null })),
    http.patch(me, async ({ request }) => {
      const update = await request.json() as ProfileUpdate;
      saved.push(update);
      return HttpResponse.json({ ...profile, ...update });
    }),
  );
  showIdentity();

  const currencyInput = await screen.findByRole('combobox', { name: 'Default currency' }) as HTMLInputElement;
  const zoneInput = screen.getByRole('combobox', { name: 'Time zone' }) as HTMLInputElement;
  expect(currencyInput.value).toMatch(/^[A-Z]{3}$/);
  expect(zoneInput.value.length).toBeGreaterThan(0);

  // Search currency by name and select via option click.
  fireEvent.focus(currencyInput);
  fireEvent.change(currencyInput, { target: { value: 'japanese yen' } });
  fireEvent.click(await screen.findByRole('option', { name: /JPY/ }));
  expect(currencyInput.value).toBe('JPY');

  // Search time zone by city and select via keyboard Enter.
  fireEvent.focus(zoneInput);
  fireEvent.change(zoneInput, { target: { value: 'tokyo' } });
  await screen.findByRole('option', { name: 'Asia/Tokyo' });
  fireEvent.keyDown(zoneInput, { key: 'Enter' });
  expect(zoneInput.value).toBe('Asia/Tokyo');

  fireEvent.change(screen.getByLabelText('Username'), { target: { value: 'auto_user' } });
  fireEvent.click(screen.getByRole('button', { name: 'Finish setup' }));

  await waitFor(() => expect(saved).toEqual([{
    username: 'auto_user',
    defaultCurrency: 'JPY',
    timeZone: 'Asia/Tokyo',
  }]));
});

test('supports forgot password request from sign-in dialog', async () => {
  let resetEmail = '';
  worker.use(
    http.get(me, () => new HttpResponse(null, { status: 401 })),
    http.post('/api/v1/auth/password-reset/request', async ({ request }) => {
      const body = await request.json() as { email: string };
      resetEmail = body.email;
      return new HttpResponse(null, { status: 204 });
    }),
  );
  showIdentity();
  fireEvent.click((await screen.findAllByRole('button', { name: 'Sign in' }))[0]!);
  const dialog = await screen.findByRole('dialog');
  fireEvent.click(within(dialog).getByRole('button', { name: 'Forgot password?' }));
  fireEvent.change(within(dialog).getByLabelText('Email'), { target: { value: 'alice@example.test' } });
  fireEvent.click(within(dialog).getByRole('button', { name: 'Send reset link' }));
  expect(await within(dialog).findByText(/If an account uses that email address/)).toBeTruthy();
  expect(resetEmail).toBe('alice@example.test');
});

test('shows account security card and sets password for Google-linked account', async () => {
  let savedPayload: unknown = null;
  worker.use(
    http.post('/api/v1/me/password', async ({ request }) => {
      savedPayload = await request.json();
      return HttpResponse.json({
        hasPassword: true,
        email: 'google.name@example.test',
        emailVerified: true,
        googleLinked: true,
        googleEmail: 'google.name@example.test',
      });
    }),
  );
  showIdentity();
  expect(await screen.findByRole('heading', { name: 'Sign-in & security' })).toBeTruthy();
  fireEvent.click(await screen.findByRole('button', { name: 'Set password' }));
  fireEvent.change(screen.getByLabelText('New password'), { target: { value: 'StrongPass1!' } });
  fireEvent.click(screen.getByRole('button', { name: 'Set password' }));
  expect(await screen.findByText(/Password saved/)).toBeTruthy();
  expect(savedPayload).toEqual({
    email: 'google.name@example.test',
    newPassword: 'StrongPass1!',
  });
});

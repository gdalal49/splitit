import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import type { FormEvent } from 'react';
import { useState } from 'react';
import { useLocation, useNavigate } from 'react-router';
import { actionClass, fieldClass } from '../collaboration/workspace';
import {
  loadAuthMethods,
  requestEmailVerification,
  setOrChangePassword,
  startGoogleLink,
} from './profile-api';

const authMethodsKey = ['auth-methods'] as const;

const linkMessages: Record<string, { tone: 'status' | 'alert'; text: string }> = {
  'google-linked': { tone: 'status', text: 'Google account linked to this profile.' },
  'already-linked': { tone: 'alert', text: 'That Google account is already linked to a different account. Accounts are never merged automatically.' },
  'slot-taken': { tone: 'alert', text: 'This profile already has a different Google account linked.' },
  failed: { tone: 'alert', text: 'Google account linking did not complete. Try again.' },
};

export function AccountSecurityCard() {
  const client = useQueryClient();
  const location = useLocation();
  const navigate = useNavigate();
  const params = new URLSearchParams(location.search);
  const linkStatus = params.get('link');
  const linkFeedback = linkStatus ? linkMessages[linkStatus] : undefined;

  const [passwordOpen, setPasswordOpen] = useState(false);
  const [email, setEmail] = useState('');
  const [currentPassword, setCurrentPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');

  const methods = useQuery({
    queryKey: authMethodsKey,
    queryFn: ({ signal }) => loadAuthMethods(signal),
  });

  const resend = useMutation({
    mutationFn: requestEmailVerification,
  });

  const savePassword = useMutation({
    mutationFn: () => setOrChangePassword({
      email: !methods.data?.hasPassword && email.trim() ? email.trim() : undefined,
      currentPassword: methods.data?.hasPassword ? currentPassword : undefined,
      newPassword,
    }),
    onSuccess: (updated) => {
      client.setQueryData(authMethodsKey, updated);
      setCurrentPassword('');
      setNewPassword('');
      setEmail('');
      setPasswordOpen(false);
    },
  });

  const linkGoogle = useMutation({
    mutationFn: startGoogleLink,
    onSuccess: (url) => {
      window.location.assign(url);
    },
  });

  function dismissLinkNotice() {
    params.delete('link');
    const search = params.toString();
    void navigate({ pathname: location.pathname, search: search ? `?${search}` : '' }, { replace: true });
  }

  function handlePasswordSubmit(event: FormEvent) {
    event.preventDefault();
    savePassword.mutate();
  }

  return (
    <section className="workspace-panel surface-stack" aria-labelledby="account-security-heading">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 id="account-security-heading" className="panel-title">Sign-in &amp; security</h3>
      </div>

      {linkFeedback && (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-md border px-3 py-2 text-sm"
          role={linkFeedback.tone === 'alert' ? 'alert' : 'status'}>
          <span>{linkFeedback.text}</span>
          <button type="button" className="underline text-xs" onClick={dismissLinkNotice}>Dismiss</button>
        </div>
      )}

      {methods.isPending && <p className="text-sm text-neutral-600">Loading sign-in methods…</p>}
      {methods.isError && <p role="alert" className="text-sm text-red-900">Could not load sign-in methods.</p>}

      {methods.data && (
        <div className="surface-stack">
          <div className="flex flex-wrap items-center justify-between gap-3 border-b border-black/10 pb-3">
            <div>
              <strong className="block text-sm">Email &amp; password</strong>
              {methods.data.hasPassword ? (
                <div className="mt-1 flex flex-wrap items-center gap-2 text-sm text-neutral-600">
                  <span>{methods.data.email}</span>
                  <span className={`settings-meta-pill ${methods.data.emailVerified ? '' : 'text-amber-900'}`}>
                    {methods.data.emailVerified ? 'Verified' : 'Unverified'}
                  </span>
                </div>
              ) : (
                <small className="text-neutral-600">No password set yet. Add one to sign in without Google.</small>
              )}
            </div>
            <div className="flex flex-wrap gap-2">
              {methods.data.hasPassword && !methods.data.emailVerified && (
                <button type="button" className={actionClass}
                  disabled={resend.isPending || resend.isSuccess}
                  onClick={() => resend.mutate()}>
                  {resend.isPending ? 'Sending…' : resend.isSuccess ? 'Verification sent' : 'Resend verification'}
                </button>
              )}
              <button type="button" className={actionClass}
                onClick={() => {
                  savePassword.reset();
                  if (!passwordOpen && !methods.data.hasPassword && methods.data.googleEmail) {
                    setEmail(methods.data.googleEmail);
                  }
                  setPasswordOpen((open) => !open);
                }}>
                {passwordOpen ? 'Close' : methods.data.hasPassword ? 'Change password' : 'Set password'}
              </button>
            </div>
          </div>

          {resend.isError && <p role="alert" className="text-sm text-red-900">{resend.error.message}</p>}
          {savePassword.isSuccess && !passwordOpen && (
            <p role="status" className="text-sm">Password saved. Other signed-in devices were signed out.</p>
          )}

          {passwordOpen && (
            <form className="surface-stack rounded-md border border-black/10 p-3" onSubmit={handlePasswordSubmit}>
              {!methods.data.hasPassword && (
                <label className="block text-sm font-semibold">
                  Email address
                  <input className={fieldClass} type="email" required maxLength={320}
                    value={email} onChange={(e) => setEmail(e.target.value)} />
                  {methods.data.googleEmail && (
                    <span className="mt-1 block text-xs font-normal text-neutral-600">
                      Matching your verified Google email verifies it immediately.
                    </span>
                  )}
                </label>
              )}
              {methods.data.hasPassword && (
                <label className="block text-sm font-semibold">
                  Current password
                  <input className={fieldClass} type="password" autoComplete="current-password"
                    required maxLength={128}
                    value={currentPassword} onChange={(e) => setCurrentPassword(e.target.value)} />
                </label>
              )}
              <label className="block text-sm font-semibold">
                New password
                <input className={fieldClass} type="password" autoComplete="new-password"
                  required minLength={8} maxLength={128}
                  value={newPassword} onChange={(e) => setNewPassword(e.target.value)} />
              </label>
              {savePassword.isError && <p role="alert" className="text-sm text-red-900">{savePassword.error.message}</p>}
              <div className="workspace-action-row modal-actions">
                <button type="button" className={actionClass} onClick={() => setPasswordOpen(false)}>Cancel</button>
                <button type="submit" className={`${actionClass} primary-action`} disabled={savePassword.isPending}>
                  {savePassword.isPending ? 'Saving…' : methods.data.hasPassword ? 'Update password' : 'Set password'}
                </button>
              </div>
            </form>
          )}

          <div className="flex flex-wrap items-center justify-between gap-3">
            <div>
              <strong className="block text-sm">Google account</strong>
              {methods.data.googleLinked ? (
                <small className="text-neutral-600">
                  Linked{methods.data.googleEmail ? ` (${methods.data.googleEmail})` : ''}.
                </small>
              ) : (
                <small className="text-neutral-600">Link Google to sign in with either method.</small>
              )}
            </div>
            {methods.data.googleLinked ? (
              <span className="settings-meta-pill">Linked</span>
            ) : (
              <button type="button" className={actionClass}
                disabled={linkGoogle.isPending}
                onClick={() => linkGoogle.mutate()}>
                {linkGoogle.isPending ? 'Redirecting…' : 'Link Google account'}
              </button>
            )}
          </div>
          {linkGoogle.isError && <p role="alert" className="text-sm text-red-900">{linkGoogle.error.message}</p>}
        </div>
      )}
    </section>
  );
}

import { useMutation } from '@tanstack/react-query';
import type { FormEvent } from 'react';
import { useEffect, useState } from 'react';
import { actionClass, fieldClass } from '../collaboration/workspace';
import { confirmEmailVerification, confirmPasswordReset } from './profile-api';

function extractFragmentToken(expectedPath: string): string | null {
  if (location.pathname !== expectedPath) return null;
  const raw = new URLSearchParams(location.hash.slice(1)).get('token');
  // Always strip the single-use token from the URL immediately to prevent history/Referer leakage.
  if (location.hash) history.replaceState(null, '', expectedPath);
  return raw && /^[A-Za-z0-9_-]{43}$/.test(raw) ? raw : null;
}

export function VerifyEmailPage() {
  const [token] = useState(() => extractFragmentToken('/verify-email'));
  useEffect(() => {
    document.title = 'Verify email · SplitIt';
    return () => { document.title = 'SplitIt'; };
  }, []);

  const verify = useMutation({
    mutationFn: () => confirmEmailVerification(token ?? ''),
  });

  return (
    <section className="workspace-panel standalone-card surface-stack mt-8" aria-labelledby="verify-email-heading">
      <h1 id="verify-email-heading" className="section-title">Confirm your email</h1>
      {!token ? (
        <>
          <p role="alert">This verification link is invalid or incomplete. Request a new link from your profile settings.</p>
          <a className={actionClass} href="/">Back to SplitIt</a>
        </>
      ) : verify.isSuccess ? (
        <>
          <p role="status">Your email address is verified. People can now find you by email for invitations and guest claims.</p>
          <a className={`${actionClass} primary-action`} href="/">Continue to SplitIt</a>
        </>
      ) : (
        <>
          <p>Confirm below to mark your email address as verified. Opening this page alone does not use the link.</p>
          {verify.isError && <p role="alert" className="text-sm text-red-900">{verify.error.message}</p>}
          <div className="workspace-action-row">
            <a className={actionClass} href="/">Cancel</a>
            <button type="button" className={`${actionClass} primary-action`}
              disabled={verify.isPending} onClick={() => verify.mutate()}>
              {verify.isPending ? 'Verifying…' : 'Verify email'}
            </button>
          </div>
        </>
      )}
    </section>
  );
}

export function ResetPasswordPage() {
  const [token] = useState(() => extractFragmentToken('/reset-password'));
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [mismatch, setMismatch] = useState(false);

  useEffect(() => {
    document.title = 'Reset password · SplitIt';
    return () => { document.title = 'SplitIt'; };
  }, []);

  const reset = useMutation({
    mutationFn: () => confirmPasswordReset(token ?? '', password),
  });

  function submit(event: FormEvent) {
    event.preventDefault();
    if (password !== confirm) {
      setMismatch(true);
      return;
    }
    setMismatch(false);
    reset.mutate();
  }

  return (
    <section className="workspace-panel standalone-card surface-stack mt-8" aria-labelledby="reset-password-heading">
      <h1 id="reset-password-heading" className="section-title">Choose a new password</h1>
      {!token ? (
        <>
          <p role="alert">This reset link is invalid or incomplete. Request a new one from the sign-in dialog.</p>
          <a className={actionClass} href="/">Back to SplitIt</a>
        </>
      ) : reset.isSuccess ? (
        <>
          <p role="status">Your password has been updated and all previous sessions were signed out.</p>
          <a className={`${actionClass} primary-action`} href="/">Sign in with new password</a>
        </>
      ) : (
        <form className="surface-stack" onSubmit={submit}>
          <label className="block text-sm font-semibold">
            New password
            <input className={fieldClass} type="password" autoComplete="new-password"
              required minLength={8} maxLength={128}
              value={password} onChange={(e) => { setPassword(e.target.value); setMismatch(false); }} />
          </label>
          <label className="block text-sm font-semibold">
            Confirm new password
            <input className={fieldClass} type="password" autoComplete="new-password"
              required minLength={8} maxLength={128}
              value={confirm} onChange={(e) => { setConfirm(e.target.value); setMismatch(false); }} />
          </label>
          {mismatch && <p role="alert" className="text-sm text-red-900">Passwords do not match.</p>}
          {reset.isError && <p role="alert" className="text-sm text-red-900">{reset.error.message}</p>}
          <div className="workspace-action-row">
            <a className={actionClass} href="/">Cancel</a>
            <button type="submit" className={`${actionClass} primary-action`} disabled={reset.isPending}>
              {reset.isPending ? 'Updating…' : 'Update password'}
            </button>
          </div>
        </form>
      )}
    </section>
  );
}

import { useMutation } from '@tanstack/react-query';
import type { FormEvent } from 'react';
import { useEffect, useRef, useState } from 'react';
import type { Profile } from '../../shared/api/generated/types.gen';
import { WorkspaceIcon } from '../../app/WorkspaceIcon';
import { rememberClaimForSignIn } from '../collaboration/claim-link';
import { actionClass, fieldClass } from '../collaboration/workspace';
import { registerAccount, requestPasswordReset, signInWithPassword } from './profile-api';

export const returnHandoff = 'return-after-signin';

export function SignInDialog({ initialMode, expired, result, onClose, onAuthenticated }: {
  initialMode: 'login' | 'register';
  expired: boolean;
  result: string | null;
  onClose: () => void;
  onAuthenticated: (profile: Profile) => void;
}) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const [mode, setMode] = useState<'login' | 'register' | 'forgot'>(initialMode);
  const [displayName, setDisplayName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');

  useEffect(() => {
    const dialog = dialogRef.current;
    if (dialog && !dialog.open) dialog.showModal();
    return () => {
      if (dialog?.open) dialog.close();
    };
  }, []);

  const auth = useMutation({
    mutationFn: async () => {
      if (mode === 'register') {
        return registerAccount({ displayName: displayName.trim(), email: email.trim(), password });
      }
      return signInWithPassword({ email: email.trim(), password });
    },
    onSuccess: (account) => {
      rememberClaimForSignIn();
      onAuthenticated(account);
    },
  });

  const resetRequest = useMutation({
    mutationFn: () => requestPasswordReset(email.trim()),
  });

  function switchMode(next: 'login' | 'register' | 'forgot') {
    setMode(next);
    auth.reset();
    resetRequest.reset();
  }

  function handleSubmit(event: FormEvent) {
    event.preventDefault();
    if (mode === 'forgot') {
      resetRequest.mutate();
    } else {
      auth.mutate();
    }
  }

  return (
    <dialog
      ref={dialogRef}
      className="app-modal sign-in-modal"
      aria-labelledby="sign-in-heading"
      onCancel={(event) => {
        event.preventDefault();
        if (!auth.isPending && !resetRequest.isPending) onClose();
      }}
      onClick={(event) => {
        if (event.target === dialogRef.current && !auth.isPending && !resetRequest.isPending) onClose();
      }}
    >
      <div className="app-modal-body sign-in-card">
        <header className="app-modal-header">
          <h2 id="sign-in-heading" className="section-title">
            {mode === 'register' ? 'Create your account' : mode === 'forgot' ? 'Reset password' : 'Welcome back'}
          </h2>
          <button
            type="button"
            className="dashboard-close"
            aria-label="Close sign in dialog"
            disabled={auth.isPending || resetRequest.isPending}
            onClick={onClose}
          >
            <WorkspaceIcon name="close" />
          </button>
        </header>

        {expired && <p className="status-note" role="status">Your session ended. Sign in to continue.</p>}
        {result === 'failed' && <p role="alert" className="text-sm text-red-900">Google Sign-In did not complete. Try again.</p>}
        {result === 'unavailable' && <p role="alert" className="text-sm text-red-900">Google Sign-In is unavailable.</p>}

        {mode !== 'forgot' && (
          <>
            <a className={`${actionClass} sign-in-google`} href="/oauth2/authorization/google" onClick={() => {
              rememberClaimForSignIn();
              if (location.pathname !== '/') sessionStorage.setItem(returnHandoff, location.pathname + location.search);
            }}>Sign in with Google</a>

            <div className="sign-in-divider" aria-hidden="true"><span>or</span></div>

            <div className="sign-in-tabs" role="tablist" aria-label="Email authentication mode">
              <button type="button" role="tab" aria-selected={mode === 'login'}
                onClick={() => switchMode('login')}>Sign in with email</button>
              <button type="button" role="tab" aria-selected={mode === 'register'}
                onClick={() => switchMode('register')}>Create account</button>
            </div>
          </>
        )}

        <form className="surface-stack" onSubmit={handleSubmit}>
          {mode === 'register' && (
            <label className="block text-sm font-semibold">
              Display name
              <input className={fieldClass} type="text" name="displayName" autoComplete="name"
                required maxLength={100} value={displayName} onChange={(e) => setDisplayName(e.target.value)} />
            </label>
          )}
          <label className="block text-sm font-semibold">
            Email
            <input className={fieldClass} type="email" name="email" autoComplete="email"
              required maxLength={320} value={email} onChange={(e) => setEmail(e.target.value)} />
          </label>
          {mode !== 'forgot' && (
            <label className="block text-sm font-semibold">
              Password
              <input className={fieldClass} type="password" name="password"
                autoComplete={mode === 'register' ? 'new-password' : 'current-password'}
                required minLength={mode === 'register' ? 8 : 1} maxLength={128}
                value={password} onChange={(e) => setPassword(e.target.value)} />
              {mode === 'register' && <span className="mt-1 block text-xs font-normal text-neutral-600">At least 8 characters.</span>}
            </label>
          )}
          {mode === 'login' && (
            <button type="button" className="self-start text-xs font-semibold underline"
              onClick={() => switchMode('forgot')}>Forgot password?</button>
          )}
          {mode === 'forgot' && resetRequest.isSuccess && (
            <p role="status" className="status-note">
              If an account uses that email address, we sent a password reset link.
            </p>
          )}
          {auth.isError && <p role="alert" className="text-sm text-red-900">{auth.error.message}</p>}
          {resetRequest.isError && <p role="alert" className="text-sm text-red-900">{resetRequest.error.message}</p>}
          <button className={`${actionClass} primary-action sign-in-submit`} type="submit"
            disabled={auth.isPending || resetRequest.isPending}>
            {mode === 'forgot'
              ? (resetRequest.isPending ? 'Sending link…' : 'Send reset link')
              : auth.isPending
                ? (mode === 'register' ? 'Creating account…' : 'Signing in…')
                : (mode === 'register' ? 'Create account' : 'Sign in')}
          </button>
          {mode === 'forgot' && (
            <button type="button" className="self-center text-xs font-semibold underline"
              onClick={() => switchMode('login')}>Back to sign in</button>
          )}
        </form>
      </div>
    </dialog>
  );
}

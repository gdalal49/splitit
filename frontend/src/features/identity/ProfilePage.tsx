import { useMutation, useQueryClient } from '@tanstack/react-query';
import type { FormEvent } from 'react';
import { useEffect, useRef, useState } from 'react';
import { Link, useLocation, useNavigate } from 'react-router';
import type { Profile, ProfileUpdate } from '../../shared/api/generated/types.gen';
import { Toast } from '../../app/Toast';
import { WorkspaceIcon } from '../../app/WorkspaceIcon';
import { actionClass, fieldClass } from '../collaboration/workspace';
import { AccountSecurityCard } from './AccountSecurityCard';
import { detectDeviceDefaults, getCurrencyOptions, getTimeZoneOptions } from './locale-defaults';
import { saveProfile, signOut } from './profile-api';
import { SearchableSelect } from './SearchableSelect';

export const profileKey = ['current-profile'] as const;

export const avatars = [
  { id: 'fox', label: 'Fox', icon: '🦊' },
  { id: 'frog', label: 'Frog', icon: '🐸' },
  { id: 'otter', label: 'Otter', icon: '🦦' },
  { id: 'octopus', label: 'Octopus', icon: '🐙' },
  { id: 'raccoon', label: 'Raccoon', icon: '🦝' },
  { id: 'alien', label: 'Alien', icon: '👽' },
] as const;

export const avatarKey = (id: string) => `splitit-avatar:${id}`;

export function readAvatar(id: string) {
  try {
    const saved = localStorage.getItem(avatarKey(id));
    if (saved && avatars.some((avatar) => avatar.id === saved)) return saved;
  } catch { /* Use the default avatar when storage is unavailable. */ }
  return avatars[0].id;
}

function initialFields(profile: Profile) {
  return {
    displayName: profile.displayName,
    username: profile.username ?? '',
    defaultCurrency: profile.defaultCurrency ?? '',
    timeZone: profile.timeZone ?? '',
  };
}

export function EditProfileModalRoute({ profile, avatarId, onAvatarSaved }: {
  profile: Profile; avatarId: string; onAvatarSaved: (value: string) => void;
}) {
  const navigate = useNavigate();
  const dialogRef = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const dialog = dialogRef.current;
    if (dialog && !dialog.open) dialog.showModal();
    return () => {
      if (dialog?.open) dialog.close();
    };
  }, []);
  const close = () => void navigate('/profile', { replace: true });
  return (
    <>
      <ProfileOverview profile={profile} avatarId={avatarId} />
      <dialog ref={dialogRef} className="app-modal app-modal-wide" aria-labelledby="profile-modal-heading"
        onCancel={(event) => { event.preventDefault(); close(); }}
        onClick={(event) => { if (event.target === dialogRef.current) close(); }}>
        <div className="app-modal-body">
          <header className="app-modal-header">
            <h2 id="profile-modal-heading" className="panel-title">Edit profile</h2>
            <button type="button" className="dashboard-close" aria-label="Close edit profile" onClick={close}>
              <WorkspaceIcon name="close" />
            </button>
          </header>
          <ProfileForm profile={profile} avatarId={avatarId} onAvatarSaved={onAvatarSaved}
            onCancel={close}
            onSaved={() => void navigate('/profile', { replace: true, state: { saved: true } })} />
        </div>
      </dialog>
    </>
  );
}

export function ProfileScreen({ profile, setup = false, avatarId, onAvatarSaved, onSaved }: {
  profile: Profile; setup?: boolean; avatarId: string; onAvatarSaved: (value: string) => void; onSaved?: () => void;
}) {
  return (
    <div className="workspace-page settings-page settings-profile">
      <header className="settings-heading">
        {!setup && <Link className="ledger-back" to="/profile">Back to profile</Link>}
        <h2 id="profile-heading" className="workspace-title">{setup ? `Welcome, ${profile.displayName}` : 'Edit profile'}</h2>
        {setup && <p>Set up your profile before you start splitting expenses.</p>}
      </header>
      <section className="workspace-panel workspace-form settings-card" aria-labelledby="profile-details-heading">
        <h3 id="profile-details-heading" className="panel-title">Profile details</h3>
        <ProfileForm profile={profile} setup={setup} avatarId={avatarId} onAvatarSaved={onAvatarSaved} onSaved={onSaved} />
      </section>
      {setup && <SignOutButton />}
    </div>
  );
}

function ProfileForm({ profile, setup = false, avatarId, onAvatarSaved, onSaved, onCancel }: {
  profile: Profile; setup?: boolean; avatarId: string; onAvatarSaved: (value: string) => void; onSaved?: () => void; onCancel?: () => void;
}) {
  const [selectedAvatar, setSelectedAvatar] = useState(avatarId);
  const [avatarSaved, setAvatarSaved] = useState(false);
  const [detected] = useState(() => (setup ? detectDeviceDefaults() : null));
  const [currencies] = useState(getCurrencyOptions);
  const [timeZones] = useState(getTimeZoneOptions);
  const client = useQueryClient();
  const [draft, setDraft] = useState<ProfileUpdate>(() => {
    if (!setup || !detected) return {};
    const initial: ProfileUpdate = {};
    if (!profile.defaultCurrency) initial.defaultCurrency = detected.currency;
    if (!profile.timeZone) initial.timeZone = detected.timeZone;
    return initial;
  });
  const previous = initialFields(profile);
  const fields = { ...previous, ...draft };

  const save = useMutation({
    mutationFn: saveProfile,
    gcTime: 0,
    onSuccess: async (saved) => {
      await client.cancelQueries({ queryKey: profileKey });
      onAvatarSaved(selectedAvatar);
      client.setQueryData(profileKey, saved);
      setDraft({});
      onSaved?.();
    },
  });

  function change(key: keyof ProfileUpdate, value: string) {
    save.reset();
    setAvatarSaved(false);
    setDraft((current) => {
      const next = { ...current, [key]: value };
      if (value === previous[key]) delete next[key];
      return next;
    });
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!setup && Object.keys(draft).length === 0) {
      onAvatarSaved(selectedAvatar);
      setAvatarSaved(true);
      onSaved?.();
      return;
    }
    save.mutate(draft);
  }

  return (
    <form className="settings-form workspace-form" onSubmit={submit}>
      <fieldset disabled={save.isPending} className="settings-form">
        <div className="settings-fields">
          <label className="block font-medium">
            Display name
            <input className={fieldClass} value={fields.displayName} required maxLength={100}
              autoComplete="name" onChange={(event) => change('displayName', event.target.value)} />
          </label>
          <div>
            <label className="block font-medium">
              Username
              <input className={fieldClass} value={fields.username} required maxLength={32} pattern="[A-Za-z0-9_]{1,32}"
                autoComplete="username" autoCapitalize="none" spellCheck={false} aria-describedby="username-hint"
                onChange={(event) => change('username', event.target.value)} />
            </label>
            <p id="username-hint" className="text-sm text-neutral-600">Use letters, digits or underscores. Usernames are case-insensitive.</p>
          </div>
          <div>
            <SearchableSelect
              label="Default currency"
              value={fields.defaultCurrency}
              options={currencies}
              required={setup}
              placeholder="Search currency (e.g. INR, Rupee)"
              describedBy="currency-hint"
              autoCapitalize="characters"
              normalizeQuery={(raw) => raw}
              onChange={(value) => change('defaultCurrency', value)}
            />
            <p id="currency-hint" className="text-sm text-neutral-600">
              {setup && detected && !profile.defaultCurrency
                ? 'Detected from your device. Search by code or name to change.'
                : 'Search by three-letter code or currency name.'}
            </p>
          </div>
          <div>
            <SearchableSelect
              label="Time zone"
              value={fields.timeZone}
              options={timeZones}
              required={setup}
              placeholder="Search time zone (e.g. Asia/Kolkata)"
              describedBy="timezone-hint"
              autoCapitalize="none"
              onChange={(value) => change('timeZone', value)}
            />
            {setup && detected && !profile.timeZone && (
              <p id="timezone-hint" className="text-sm text-neutral-600">
                Detected from your device. Search by region or city to change.
              </p>
            )}
          </div>
        </div>
        <fieldset className="settings-avatar-picker">
          <legend className="font-semibold">Choose an avatar</legend>
          <p>Your choice applies to this browser.</p>
          <div className="settings-avatar-options">
            {avatars.map((avatar) => <label key={avatar.id} className="settings-avatar-option">
              <input name="profile-avatar" type="radio" checked={avatar.id === selectedAvatar}
                onChange={() => { setSelectedAvatar(avatar.id); setAvatarSaved(false); save.reset(); }} />
              <span aria-hidden="true">{avatar.icon}</span><small>{avatar.label}</small>
            </label>)}
          </div>
        </fieldset>
        <div className="settings-save workspace-action-row modal-actions">
          {!setup && !save.isPending && (onCancel
            ? <button className={actionClass} type="button" onClick={onCancel}>Cancel</button>
            : <Link className={actionClass} to="/profile">Cancel</Link>)}
          <button className={`${actionClass} primary-action`} type="submit">
            {save.isPending ? 'Saving…' : setup ? 'Finish setup' : 'Save profile'}
          </button>
        </div>
      </fieldset>
      {(save.isSuccess || avatarSaved) && <p role="status">Profile saved.</p>}
      {save.isError && <p role="alert">{save.error.message}</p>}
    </form>
  );
}

export function ProfileOverview({ profile, avatarId }: { profile: Profile; avatarId: string }) {
  const location = useLocation();
  const navigate = useNavigate();
  const [dismissedKey, setDismissedKey] = useState<string | null>(null);
  const showSaved = Boolean((location.state as { saved?: boolean } | null)?.saved) && dismissedKey !== location.key;
  const dismissToast = () => {
    setDismissedKey(location.key);
    void navigate(location.pathname, { replace: true, state: null });
  };

  return <section className="workspace-page settings-page settings-profile" aria-labelledby="profile-heading">
    <header className="settings-heading">
      <h2 id="profile-heading" className="workspace-title">Profile &amp; settings</h2>
    </header>
    {showSaved && <Toast message="Profile saved." onDismiss={dismissToast} />}
    <div className="settings-identity">
      <span className="settings-avatar" aria-hidden="true">{avatars.find((avatar) => avatar.id === avatarId)?.icon}</span>
      <div>
        <strong>{profile.displayName}</strong>
        <small>@{profile.username}</small>
        {(profile.defaultCurrency || profile.timeZone) && (
          <div className="settings-identity-meta">
            {profile.defaultCurrency && <span className="settings-meta-pill">{profile.defaultCurrency}</span>}
            {profile.timeZone && <span className="settings-meta-pill">{profile.timeZone}</span>}
          </div>
        )}
      </div>
    </div>
    <Link className="workspace-panel settings-destination" to="/profile/edit">
      <span className="settings-glyph"><WorkspaceIcon name="edit" /></span>
      <span><strong>Edit profile</strong><small>Update your name, username, avatar, and defaults.</small></span>
      <WorkspaceIcon name="next" />
    </Link>
    <Link className="workspace-panel settings-destination" to="/notification-preferences">
      <span className="settings-glyph"><WorkspaceIcon name="inbox" /></span>
      <span><strong>Notification preferences</strong><small>Choose what you hear about.</small></span>
      <WorkspaceIcon name="next" />
    </Link>
    <AccountSecurityCard />
    <SignOutButton />
  </section>;
}

function SignOutButton({ disabled = false }: { disabled?: boolean }) {
  const client = useQueryClient();
  const logout = useMutation({
    mutationFn: signOut,
    gcTime: 0,
    onSuccess: async () => {
      await client.cancelQueries({ queryKey: profileKey });
      await client.cancelQueries({ queryKey: ['collaboration'] });
      client.removeQueries({ queryKey: ['collaboration'] });
      history.replaceState(null, '', '/');
      client.setQueryData(profileKey, null);
    },
  });

  return <footer className="settings-signout">
    <button className="workspace-panel settings-destination settings-signout-button" type="button"
      disabled={disabled || logout.isPending} onClick={() => logout.mutate()}>
      <span className="settings-glyph"><WorkspaceIcon name="signOut" /></span>
      <strong>{logout.isPending ? 'Signing out…' : 'Sign out'}</strong>
    </button>
    {logout.isError && <p role="alert">{logout.error.message}</p>}
  </footer>;
}

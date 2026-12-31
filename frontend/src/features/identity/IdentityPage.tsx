import { useQuery, useQueryClient } from '@tanstack/react-query';
import { lazy, Suspense, useContext, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { BrowserRouter, Link, Navigate, Route, Routes, useLocation, useNavigate } from 'react-router';
import type { Profile } from '../../shared/api/generated/types.gen';
import { sessionExpiredEvent } from '../../shared/api/session';
import { ErrorBoundary } from '../../app/ErrorBoundary';
import { SkeletonRows } from '../../app/Skeleton';
import { StandaloneHeader } from '../../app/StandaloneHeader';
import { TabRecoveryContext } from '../../app/tab-recovery';
import { WorkspaceShell } from '../../app/WorkspaceShell';
import { clearClaimHandoff, pendingClaimFromBrowser } from '../collaboration/claim-link';
import { actionClass } from '../collaboration/workspace';
import { LandingPage } from './LandingPage';
import { avatarKey, avatars, profileKey, ProfileScreen, readAvatar } from './ProfilePage';
import { loadProfile } from './profile-api';
import { returnHandoff, SignInDialog } from './SignInDialog';

const Dashboard = lazy(() => import('../dashboard/Dashboard').then((m) => ({ default: m.Dashboard })));
const FriendsPage = lazy(() => import('../collaboration/FriendsPage').then((m) => ({ default: m.FriendsPage })));
const InvitationsPage = lazy(() => import('../collaboration/InvitationsPage').then((m) => ({ default: m.InvitationsPage })));
const GroupsPage = lazy(() => import('../collaboration/GroupsPage').then((m) => ({ default: m.GroupsPage })));
const CreateGroupPage = lazy(() => import('../collaboration/GroupsPage').then((m) => ({ default: m.CreateGroupPage })));
const GroupDetailPage = lazy(() => import('../collaboration/GroupsPage').then((m) => ({ default: m.GroupDetailPage })));
const ExpensesPage = lazy(() => import('../expenses/ExpensesPage').then((m) => ({ default: m.ExpensesPage })));
const FinancePage = lazy(() => import('../finance/FinancePage').then((m) => ({ default: m.FinancePage })));
const ActivityPage = lazy(() => import('../activity/ActivityPages').then((m) => ({ default: m.ActivityPage })));
const NotificationsPage = lazy(() => import('../activity/ActivityPages').then((m) => ({ default: m.NotificationsPage })));
const PreferencesPage = lazy(() => import('../activity/ActivityPages').then((m) => ({ default: m.PreferencesPage })));
const ProfileOverview = lazy(() => import('./ProfilePage').then((m) => ({ default: m.ProfileOverview })));
const EditProfileModalRoute = lazy(() => import('./ProfilePage').then((m) => ({ default: m.EditProfileModalRoute })));

export function IdentityPage() {
  const client = useQueryClient();
  const recovery = useContext(TabRecoveryContext);
  const profile = useQuery({
    queryKey: profileKey,
    queryFn: ({ signal }) => loadProfile(signal),
    retry: false,
  });

  const [expired, setExpired] = useState(false);
  useEffect(() => {
    const endSession = () => {
      recovery?.retainAccount();
      setExpired(true);
      void client.cancelQueries({ queryKey: profileKey });
      void client.cancelQueries({ queryKey: ['collaboration'] });
      client.removeQueries({ queryKey: ['collaboration'] });
      client.setQueryData(profileKey, null);
    };
    window.addEventListener(sessionExpiredEvent, endSession);
    return () => window.removeEventListener(sessionExpiredEvent, endSession);
  }, [client, recovery]);

  useEffect(() => {
    if (profile.data === null) client.removeQueries({ queryKey: ['collaboration'] });
    if (profile.data !== undefined) recovery?.retainAccount(profile.data?.id);
  }, [profile.data, client, recovery]);

  if (profile.isPending) {
    return (
      <>
        <StandaloneHeader />
        <main id="main-content" tabIndex={-1} className="app-width py-5">
          <div className="workspace-panel standalone-card">
            <SkeletonRows label="Checking your session…" count={2} />
          </div>
        </main>
      </>
    );
  }
  if (profile.isError) {
    return (
      <>
        <StandaloneHeader />
        <main id="main-content" tabIndex={-1} className="app-width space-y-3 py-5">
          <p role="alert">Could not check your session.</p>
          <button className={actionClass} type="button" onClick={() => void profile.refetch()}>Try again</button>
        </main>
      </>
    );
  }
  if (!profile.data) {
    return (
      <UnauthenticatedView
        expired={expired}
        onAuthenticated={(account) => {
          setExpired(false);
          client.setQueryData(profileKey, account);
        }}
      />
    );
  }
  return <SignedIn key={profile.data.id} profile={profile.data} />;
}

function UnauthenticatedView({ expired, onAuthenticated }: { expired: boolean; onAuthenticated: (profile: Profile) => void }) {
  const result = new URLSearchParams(location.search).get('signin');
  const [authModal, setAuthModal] = useState<'login' | 'register' | null>(null);
  const [dismissedRecovery, setDismissedRecovery] = useState(false);
  const needsRecovery = expired || result === 'failed' || result === 'unavailable';
  const showModal = authModal !== null || (needsRecovery && !dismissedRecovery);
  const initialMode = authModal ?? 'login';

  function closeModal() {
    setAuthModal(null);
    if (needsRecovery) setDismissedRecovery(true);
  }

  return (
    <>
      <StandaloneHeader
        action={
          <button
            type="button"
            className={`${actionClass} primary-action header-signin-btn`}
            onClick={() => setAuthModal('login')}
          >
            Sign in
          </button>
        }
      />
      <main id="main-content" tabIndex={-1} className="app-width">
        <LandingPage onOpenAuth={(mode) => setAuthModal(mode)} />
      </main>
      {showModal && (
        <SignInDialog
          key={initialMode}
          initialMode={initialMode}
          expired={expired}
          result={result}
          onClose={closeModal}
          onAuthenticated={onAuthenticated}
        />
      )}
    </>
  );
}

function RouteFallback() {
  return (
    <section className="workspace-page">
      <div className="workspace-panel">
        <SkeletonRows label="Loading page…" count={4} />
      </div>
    </section>
  );
}

function SignedIn({ profile }: { profile: Profile }) {
  const recovery = useContext(TabRecoveryContext);
  const [avatarId, setAvatarId] = useState(() => readAvatar(profile.id));
  function updateAvatar(value: string) {
    setAvatarId(value);
    try { localStorage.setItem(avatarKey(profile.id), value); } catch { /* Retain the choice for this session. */ }
  }
  const [claimToken, setClaimToken] = useState(() => pendingClaimFromBrowser()
    ?? (location.pathname === '/invitations' ? recovery?.getClaim(profile.id) : null) ?? null);

  useEffect(() => {
    recovery?.setClaim(profile.id, claimToken);
  }, [claimToken, profile.id, recovery]);

  function clearRecoveredClaim() {
    recovery?.setClaim(profile.id, null);
  }

  const avatar = avatars.find((option) => option.id === avatarId) ?? avatars[0];
  if (!profile.username) {
    return (
      <>
        <StandaloneHeader />
        <main id="main-content" className="app-width">
          <ProfileScreen profile={profile} setup avatarId={avatarId} onAvatarSaved={updateAvatar} />
        </main>
      </>
    );
  }

  return (
    <BrowserRouter>
      <ClaimNavigation hasClaim={claimToken !== null} />
      {!claimToken && <ReturnAfterSignIn />}
      <WorkspaceShell accountId={profile.id} avatar={avatar.icon}>
        <RouteFocus />
        <ErrorBoundary>
          <Suspense fallback={<RouteFallback />}>
            <Routes>
              <Route index element={<Dashboard accountId={profile.id} />} />
              <Route path="/activity" element={<ActivityPage accountId={profile.id} timeZone={profile.timeZone ?? undefined} />} />
              <Route path="/notifications" element={<NotificationsPage accountId={profile.id} timeZone={profile.timeZone ?? undefined} />} />
              <Route path="/notification-preferences" element={<PreferencesPage accountId={profile.id} />} />
              <Route path="/friends" element={<FriendsPage accountId={profile.id} />} />
              <Route path="/groups" element={<GroupsPage accountId={profile.id} defaultCurrency={profile.defaultCurrency} />} />
              <Route path="/groups/new" element={<CreateGroupPage accountId={profile.id} defaultCurrency={profile.defaultCurrency} />} />
              <Route path="/groups/:groupId" element={<GroupDetailPage accountId={profile.id} />} />
              <Route path="/groups/:groupId/balances" element={<FinancePage accountId={profile.id} kind="group" />} />
              <Route path="/friends/:friendId/balances" element={<FinancePage accountId={profile.id} kind="direct" />} />
              <Route path="/groups/:groupId/expenses">
                <Route index element={<ExpensesPage accountId={profile.id} kind="group" screen="list" />} />
                <Route path="new" element={<ExpensesPage accountId={profile.id} kind="group" screen="new" />} />
                <Route path=":expenseId" element={<ExpensesPage accountId={profile.id} kind="group" screen="detail" />} />
                <Route path=":expenseId/edit" element={<ExpensesPage accountId={profile.id} kind="group" screen="edit" />} />
              </Route>
              <Route path="/friends/:friendId/expenses">
                <Route index element={<ExpensesPage accountId={profile.id} kind="direct" screen="list" />} />
                <Route path="new" element={<ExpensesPage accountId={profile.id} kind="direct" screen="new" />} />
                <Route path=":expenseId" element={<ExpensesPage accountId={profile.id} kind="direct" screen="detail" />} />
                <Route path=":expenseId/edit" element={<ExpensesPage accountId={profile.id} kind="direct" screen="edit" />} />
              </Route>
              <Route path="/invitations" element={<InvitationsPage accountId={profile.id} claimToken={claimToken}
                dismissClaim={() => setClaimToken(null)} onClaimDecided={clearRecoveredClaim} />} />
              <Route path="/profile" element={<ProfileOverview profile={profile} avatarId={avatarId} />} />
              <Route path="/profile/edit" element={<EditProfileModalRoute profile={profile} avatarId={avatarId} onAvatarSaved={updateAvatar} />} />
              <Route path="/setup" element={<Navigate to="/" replace />} />
              <Route path="*" element={
                <section className="mt-8 space-y-3">
                  <h2 className="panel-title">Page unavailable</h2>
                  <Link className="underline" to="/">Go to Home</Link>
                </section>
              } />
            </Routes>
          </Suspense>
        </ErrorBoundary>
      </WorkspaceShell>
    </BrowserRouter>
  );
}

function RouteFocus() {
  const { pathname, search } = useLocation();
  const route = pathname + search;
  const previous = useRef(route);
  useEffect(() => {
    const sections: Record<string, string> = {
      '/': 'Home', '/groups': 'Groups', '/friends': 'Friends', '/activity': 'Activity',
      '/invitations': 'Invitations', '/notifications': 'Notifications',
      '/notification-preferences': 'Notification preferences', '/profile': 'Profile', '/profile/edit': 'Edit profile',
      '/groups/new': 'Create a group', '/setup': 'Set up SplitIt',
    };
    const title = sections[pathname]
      ?? (pathname.endsWith('/expenses/new') ? 'Record expense'
        : pathname.includes('/expenses') ? (pathname.endsWith('/edit') ? 'Edit expense'
          : pathname.endsWith('/expenses') ? 'Expenses' : 'Expense detail')
          : pathname.endsWith('/balances') ? (new URLSearchParams(search).has('payment') ? 'Payment detail' : 'Balances')
            : pathname.startsWith('/groups/') ? 'Group details' : 'Page unavailable');
    document.title = `${title} · SplitIt`;
    return () => { document.title = 'SplitIt'; };
  }, [pathname, search]);
  useLayoutEffect(() => {
    if (previous.current !== route) {
      previous.current = route;
      document.getElementById('main-content')?.focus({ preventScroll: true });
      window.scrollTo(0, 0);
    }
  }, [route]);
  return null;
}

function ClaimNavigation({ hasClaim }: { hasClaim: boolean }) {
  const processed = useRef(false);
  const location = useLocation();
  const navigate = useNavigate();
  useEffect(() => {
    if (processed.current) return;
    processed.current = true;
    clearClaimHandoff();
    if (hasClaim && (location.pathname !== '/invitations' || location.hash)) {
      void navigate('/invitations', { replace: true });
    }
  }, [hasClaim, location, navigate]);
  return null;
}

function ReturnAfterSignIn() {
  const navigate = useNavigate();
  useEffect(() => {
    const path = sessionStorage.getItem(returnHandoff);
    sessionStorage.removeItem(returnHandoff);
    if (path && /^\/(?:groups|friends|invitations|activity|notifications|notification-preferences|profile)(?:[/?]|$)/.test(path)
      && new URL(path, location.origin).origin === location.origin) {
      void navigate(path, { replace: true });
    }
  }, [navigate]);
  return null;
}

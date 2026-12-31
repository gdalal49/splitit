import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { ErrorBoundary } from './ErrorBoundary';
import { IdentityPage } from '../features/identity/IdentityPage';
import { ResetPasswordPage, VerifyEmailPage } from '../features/identity/AuthTokenPages';
import { GuestSettlement } from '../features/finance/GuestSettlement';
import { createTabRecovery, TabRecoveryContext } from './tab-recovery';
import { StandaloneHeader } from './StandaloneHeader';

function subscribeConnection(update: () => void) {
  function changed() {
    onlineManager.setOnline(navigator.onLine);
    update();
  }
  window.addEventListener('online', changed);
  window.addEventListener('offline', changed);
  return () => {
    window.removeEventListener('online', changed);
    window.removeEventListener('offline', changed);
  };
}

export function App() {
  const online = useSyncExternalStore(subscribeConnection, () => navigator.onLine);
  const [recovery] = useState(createTabRecovery);

  return (
    <>
      <a className="skip-link" href="#main-content" onClick={(event) => {
        const target = document.getElementById('main-content');
        if (target) { event.preventDefault(); target.focus(); }
      }}>Skip to content</a>
      <TabRecoveryContext value={recovery}>
        {online ? <OnlineWorkspace /> : <><StandaloneHeader online={false} /><OfflineNotice /></>}
      </TabRecoveryContext>
    </>
  );
}

function OnlineWorkspace() {
  const [queryClient] = useState(() => new QueryClient({
    defaultOptions: { mutations: { networkMode: 'always' } },
  }));
  useEffect(() => () => queryClient.clear(), [queryClient]);

  return (
    <QueryClientProvider client={queryClient}>
      <ErrorBoundary>
        {location.pathname === '/guest-settlement'
          ? <><StandaloneHeader /><main id="main-content" tabIndex={-1} className="app-width pb-12"><GuestSettlement /></main></>
          : location.pathname === '/verify-email'
            ? <><StandaloneHeader /><main id="main-content" tabIndex={-1} className="app-width pb-12"><VerifyEmailPage /></main></>
            : location.pathname === '/reset-password'
              ? <><StandaloneHeader /><main id="main-content" tabIndex={-1} className="app-width pb-12"><ResetPasswordPage /></main></>
              : <IdentityPage />}
      </ErrorBoundary>
    </QueryClientProvider>
  );
}

function OfflineNotice() {
  const [retried, setRetried] = useState(false);
  const screen = useRef<HTMLElement>(null);
  useEffect(() => { screen.current?.focus(); }, []);
  return <main ref={screen} id="main-content" tabIndex={-1} className="app-width py-8">
    <section className="workspace-panel standalone-card surface-stack">
      <h2 className="section-title">You’re offline</h2>
      <p>Reconnect to view records or make changes. Check the ledger after reconnecting if a save was interrupted.</p>
      <button className="workspace-action rounded-md border px-4 py-2.5" type="button" onClick={() => {
        if (navigator.onLine) window.dispatchEvent(new Event('online'));
        else setRetried(true);
      }}>Try again</button>
      {retried && <p role="status">Still offline. Check your connection and try again.</p>}
    </section>
  </main>;
}

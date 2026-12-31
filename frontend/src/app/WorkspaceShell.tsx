import type { ReactNode } from 'react';
import { Link, NavLink, useLocation } from 'react-router';
import { useEffect, useRef } from 'react';
import { useInbox } from '../features/activity/ActivityPages';
import { InstallAction } from './install';
import { WorkspaceIcon } from './WorkspaceIcon';

export function WorkspaceShell({ accountId, avatar, children }: { accountId: string; avatar: string; children: ReactNode }) {
  const count = useInbox(accountId).data?.unreadCount;
  const inbox = useRef<HTMLDetailsElement>(null);
  const { pathname } = useLocation();
  useEffect(() => { if (inbox.current) inbox.current.open = false; }, [pathname]);

  return (
    <div className="signed-workspace">
      <header className="app-header workspace-header">
        <div className="app-header-content">
          <Link className="app-wordmark shell-wordmark" to="/">
            <span className="shell-symbol"><WorkspaceIcon name="receipt" /></span> SplitIt
          </Link>
          <div className="workspace-controls">
            <details ref={inbox} className="inbox-menu" onKeyDown={(event) => {
              if (event.key === 'Escape' && event.currentTarget.open) {
                event.currentTarget.open = false;
                event.currentTarget.querySelector('summary')?.focus();
              }
            }}>
              <summary className="workspace-control"><WorkspaceIcon name="inbox" />Inbox{count ? <span className="inbox-count" aria-label={`${count} unread`}>{count}</span> : null}</summary>
              <nav className="inbox-links" aria-label="Inbox">
                <NavLink to="/notifications" onClick={() => { if (inbox.current) inbox.current.open = false; }}>Notifications{count ? ` (${count} unread)` : ''}</NavLink>
                <NavLink to="/invitations" onClick={() => { if (inbox.current) inbox.current.open = false; }}>Invitations</NavLink>
              </nav>
            </details>
            <InstallAction compact />
            <Link className="workspace-control account-control" to="/profile" aria-label="Account and settings"><span className="header-avatar" aria-hidden="true">{avatar}</span></Link>
          </div>
        </div>
      </header>
      <nav className="workspace-nav" aria-label="Main">
        <NavLink end to="/"><WorkspaceIcon name="home" />Home</NavLink>
        <NavLink to="/groups"><WorkspaceIcon name="groups" />Groups</NavLink>
        <NavLink to="/friends"><WorkspaceIcon name="friends" />Friends</NavLink>
        <NavLink to="/activity"><WorkspaceIcon name="activity" />Activity</NavLink>
      </nav>
      <main id="main-content" tabIndex={-1} className="app-width workspace-main">{children}</main>
    </div>
  );
}

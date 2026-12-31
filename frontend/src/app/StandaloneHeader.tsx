import type { ReactNode } from 'react';
import { InstallAction } from './install';
import { WorkspaceIcon } from './WorkspaceIcon';

export function StandaloneHeader({ online = true, action }: { online?: boolean; action?: ReactNode }) {
  return <header className="app-header">
    <div className="app-width app-header-content">
      <h1 className="app-wordmark shell-wordmark"><span className="shell-symbol"><WorkspaceIcon name="receipt" /></span> SplitIt</h1>
      <div className="workspace-controls">
        {online && <InstallAction />}
        {action}
      </div>
    </div>
  </header>;
}

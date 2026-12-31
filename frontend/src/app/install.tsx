import { useSyncExternalStore } from 'react';
import { WorkspaceIcon } from './WorkspaceIcon';

interface InstallPrompt extends Event {
  prompt(): Promise<{ outcome: 'accepted' | 'dismissed' }>;
}

let pendingPrompt: InstallPrompt | null = null;
const listeners = new Set<() => void>();

function update(event: InstallPrompt | null) {
  pendingPrompt = event;
  listeners.forEach((listener) => listener());
}

window.addEventListener('beforeinstallprompt', (event) => {
  event.preventDefault();
  update(event as InstallPrompt);
});
window.addEventListener('appinstalled', () => update(null));

function subscribe(listener: () => void) {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

export function InstallAction({ compact = false }: { compact?: boolean }) {
  const prompt = useSyncExternalStore(subscribe, () => pendingPrompt);
  return prompt && <button className={compact ? "workspace-control settings-install" : "workspace-action min-h-11 rounded-md border px-3 py-2 text-sm font-semibold"}
    aria-label="Install app" title="Install app"
    type="button" onClick={() => {
      update(null);
      void prompt.prompt().catch(() => { /* The browser may withdraw a stale prompt. */ });
    }}>{compact ? <WorkspaceIcon name="install" /> : "Install app"}</button>;
}

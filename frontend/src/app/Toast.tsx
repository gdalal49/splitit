import { useEffect } from 'react';
import { WorkspaceIcon } from './WorkspaceIcon';

export function Toast({ message, onDismiss, durationMs = 4000 }: {
  message: string; onDismiss: () => void; durationMs?: number;
}) {
  useEffect(() => {
    const timer = window.setTimeout(onDismiss, durationMs);
    return () => window.clearTimeout(timer);
  }, [message, durationMs, onDismiss]);

  return (
    <div className="floating-toast" role="status" aria-live="polite">
      <span className="floating-toast-icon" aria-hidden="true"><WorkspaceIcon name="check" /></span>
      <span>{message}</span>
      <button type="button" className="floating-toast-close" aria-label="Dismiss notification" onClick={onDismiss}>
        <WorkspaceIcon name="close" />
      </button>
    </div>
  );
}

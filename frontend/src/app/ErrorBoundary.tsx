import { Component } from 'react';
import type { ErrorInfo, ReactNode } from 'react';
import { actionClass } from '../features/collaboration/workspace';

type State = { hasError: boolean };

export class ErrorBoundary extends Component<{ children: ReactNode; fallbackTitle?: string }, State> {
  state: State = { hasError: false };

  static getDerivedStateFromError(): State {
    return { hasError: true };
  }

  componentDidCatch(error: Error, info: ErrorInfo) {
    // Surface diagnostics only in development.
    if (import.meta.env.DEV) {
      console.error('Unhandled UI error', error, info.componentStack);
    }
  }

  render() {
    if (!this.state.hasError) return this.props.children;
    return (
      <section className="workspace-panel standalone-card surface-stack" role="alert">
        <h2 className="section-title">{this.props.fallbackTitle ?? 'Something went wrong'}</h2>
        <p>This screen hit an unexpected problem. Your saved records are safe.</p>
        <div className="workspace-action-row">
          <button
            type="button"
            className={`${actionClass} primary-action`}
            onClick={() => this.setState({ hasError: false })}
          >
            Try again
          </button>
          <button
            type="button"
            className={actionClass}
            onClick={() => window.location.reload()}
          >
            Reload page
          </button>
        </div>
      </section>
    );
  }
}

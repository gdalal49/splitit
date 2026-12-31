import { useMutation, useQueryClient } from '@tanstack/react-query';
import { ApiError } from '../../shared/api/session';

export const workspaceKey = (accountId: string, ...parts: string[]) => ['collaboration', accountId, ...parts];
export const actionClass = 'workspace-action inline-flex min-h-11 items-center rounded border px-3 py-2 font-medium focus-visible:outline-2 disabled:opacity-50';
export const fieldClass = 'workspace-field mt-1 block w-full rounded border px-3 py-2 focus-visible:outline-2';

export function useWorkspaceAction<T, V>(
  accountId: string,
  action: (value: V) => Promise<T>,
  invalidate?: readonly (readonly string[])[],
) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: action,
    gcTime: 0,
    onSuccess: () => {
      if (!invalidate) {
        return client.invalidateQueries({ queryKey: workspaceKey(accountId) });
      }
      return Promise.all(
        invalidate.map((parts) => client.invalidateQueries({ queryKey: workspaceKey(accountId, ...parts) })),
      );
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status === 401) {
        void client.invalidateQueries({ queryKey: ['current-profile'] });
      }
    },
  });
}

export function QueryFailure({ error, retry }: { error: Error; retry: () => void }) {
  const inaccessible = error instanceof ApiError && [403, 404].includes(error.status);
  return <div className="space-y-2">
    <p role="alert">{error.message}</p>
    {!inaccessible && <button className={actionClass} type="button" onClick={retry}>Try again</button>}
  </div>;
}

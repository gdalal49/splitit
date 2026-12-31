import { useMutation } from '@tanstack/react-query';
import type { FormEvent } from 'react';
import { useState } from 'react';
import { lookupAccount } from '../../shared/api/generated/sdk.gen';
import type { LookupAccount } from '../../shared/api/generated/types.gen';
import { csrfHeaders, options, requireData } from '../../shared/api/session';
import { actionClass, fieldClass, useWorkspaceAction } from './workspace';

export function AccountLookup({ accountId, submitAccount, actionLabel, success, invalidate }: {
  accountId: string;
  submitAccount: (id: string) => Promise<void>;
  actionLabel: string;
  success: string;
  invalidate?: readonly (readonly string[])[];
}) {
  const [by, setBy] = useState<LookupAccount['by']>('USERNAME');
  const [value, setValue] = useState('');
  const lookup = useMutation({
    mutationFn: async (body: LookupAccount) => requireData(await lookupAccount({ ...options, body, headers: await csrfHeaders() })),
    gcTime: 0,
  });
  const action = useWorkspaceAction(accountId, submitAccount, invalidate);
  const busy = lookup.isPending || action.isPending;

  function reset() {
    lookup.reset();
    action.reset();
  }

  function switchBy(next: LookupAccount['by']) {
    if (next === by) return;
    setBy(next);
    setValue('');
    reset();
  }

  function search(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    action.reset();
    lookup.mutate({ by, value: value.trim() });
  }

  const match = lookup.data?.match;
  return (
    <div className="space-y-3">
      <form className="space-y-3" onSubmit={search}>
        <fieldset disabled={busy} className="space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className="text-sm font-semibold">Find by</span>
            <div className="lookup-segmented" role="group" aria-label="Find by">
              <button type="button" aria-pressed={by === 'USERNAME'} onClick={() => switchBy('USERNAME')}>Username</button>
              <button type="button" aria-pressed={by === 'EMAIL'} onClick={() => switchBy('EMAIL')}>Email</button>
            </div>
          </div>
          <label className="block">{by === 'EMAIL' ? 'Exact email' : 'Exact username'}
            <input className={fieldClass} required maxLength={by === 'EMAIL' ? 320 : 32}
              type={by === 'EMAIL' ? 'email' : 'text'} autoComplete="off" value={value}
              onChange={(event) => { setValue(event.target.value); reset(); }} />
          </label>
          <button className={`${actionClass} mobile-wide-action`} type="submit">{lookup.isPending ? 'Finding…' : 'Find account'}</button>
        </fieldset>
      </form>
      {lookup.isError && <p role="alert">{lookup.error.message}</p>}
      {lookup.isSuccess && !match && <p role="status">No matching account.</p>}
      {match && (
        <div className="flex flex-wrap items-center justify-between gap-3 py-2">
          <p>{match.displayName}{match.username ? ` (@${match.username})` : ''}</p>
          <button className={`${actionClass} primary-action mobile-wide-action`} type="button" disabled={action.isPending || action.isSuccess}
            onClick={() => action.mutate(match.id)}>{actionLabel}</button>
        </div>
      )}
      {action.isSuccess && <p role="status">{success}</p>}
      {action.isError && <p role="alert">{action.error.message}</p>}
    </div>
  );
}

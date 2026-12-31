import { useQuery } from '@tanstack/react-query';
import type { FormEvent } from 'react';
import {
  addGroupGuest, issueGuestClaim, listGroupInvitations, revokeGroupInvitation, sendGroupInvitation,
} from '../../shared/api/generated/sdk.gen';
import { csrfHeaders, options, requireData, requireNoContent } from '../../shared/api/session';
import { Skeleton } from '../../app/Skeleton';
import { actionClass, fieldClass, QueryFailure, useWorkspaceAction, workspaceKey } from './workspace';
import { AccountLookup } from './AccountLookup';

export function GuestForm({ accountId, groupId }: { accountId: string; groupId: string }) {
  const addGuest = useWorkspaceAction(
    accountId,
    async (displayName: string) =>
      requireData(await addGroupGuest({ ...options, path: { groupId }, body: { displayName }, headers: await csrfHeaders() })),
    [['group', groupId], ['expense-context', 'group', groupId], ['groups'], ['activity']],
  );

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const displayName = String(new FormData(form).get('displayName')).trim();
    addGuest.mutate(displayName, { onSuccess: () => form.reset() });
  }

  return (
    <form className="space-y-3 border-t border-neutral-200 pt-4" onSubmit={submit}>
      <h3 className="font-semibold">Add a guest</h3>
      <label className="block">Guest name <input className={fieldClass} name="displayName" required maxLength={100} /></label>
      <button className={`${actionClass} primary-action mobile-wide-action`} disabled={addGuest.isPending} type="submit">Add guest</button>
      {addGuest.isSuccess && <p role="status">Guest added.</p>}
      {addGuest.isError && <p role="alert">{addGuest.error.message}</p>}
    </form>
  );
}

export function GroupInvitations({ accountId, groupId, admin }: { accountId: string; groupId: string; admin: boolean }) {
  return (
    <section aria-labelledby="group-invitations" className="space-y-4 border-t border-neutral-200 pt-4">
      <h3 id="group-invitations" className="font-semibold">Invitations</h3>
      <AccountLookup accountId={accountId} actionLabel="Send group invitation" success="Invitation sent."
        invalidate={[['group-invitations', groupId], ['activity']]}
        submitAccount={async (recipient) => {
          requireNoContent(await sendGroupInvitation({ ...options, path: { groupId }, body: { accountId: recipient },
            headers: await csrfHeaders() }));
        }} />
      {admin && <PendingGroupInvites accountId={accountId} groupId={groupId} />}
    </section>
  );
}

export function GuestClaimLink({ accountId, groupId, guestId, guestName }: {
  accountId: string; groupId: string; guestId: string; guestName: string;
}) {
  const issue = useWorkspaceAction(
    accountId,
    async (email: string) =>
      requireData(await issueGuestClaim({ ...options, path: { groupId, guestId }, body: { email }, headers: await csrfHeaders() })),
    [['group', groupId]],
  );
  return (
    <details className="basis-full">
      <summary className="cursor-pointer">Issue claim link for {guestName}</summary>
      <form className="mt-3 space-y-3" onSubmit={(event) => {
        event.preventDefault();
        issue.mutate(String(new FormData(event.currentTarget).get('email')));
      }}>
        <label className="block">Guest’s Google email
          <input className={fieldClass} name="email" type="email" required maxLength={320} autoComplete="off" />
        </label>
        <button className={actionClass} disabled={issue.isPending} type="submit">Create claim link</button>
        {issue.isError && <p role="alert">{issue.error.message}</p>}
        {issue.data && (
          <label className="block">Share this link with the guest. It expires on {new Date(issue.data.expiresAt).toLocaleString()}.
            <input className={fieldClass} readOnly aria-label="Guest claim link"
              value={`${location.origin}/invitations#claim=${issue.data.token}`} onFocus={(event) => event.currentTarget.select()} />
          </label>
        )}
      </form>
    </details>
  );
}

function PendingGroupInvites({ accountId, groupId }: { accountId: string; groupId: string }) {
  const pending = useQuery({
    queryKey: workspaceKey(accountId, 'group-invitations', groupId),
    queryFn: async ({ signal }) => requireData(await listGroupInvitations({ ...options, path: { groupId }, signal })),
    retry: false,
  });
  const revoke = useWorkspaceAction(
    accountId,
    async (invitationId: string) => {
      requireNoContent(await revokeGroupInvitation({ ...options, path: { groupId, invitationId }, headers: await csrfHeaders() }));
    },
    [['group-invitations', groupId]],
  );

  if (pending.isPending) return <Skeleton label="Loading pending invitations…" lines={2} />;
  if (pending.isError) return <QueryFailure error={pending.error} retry={() => void pending.refetch()} />;
  if (pending.data.length === 0) return <p>No pending invitations.</p>;
  return (
    <>
      <ul className="divide-y divide-neutral-200">
        {pending.data.map((invitation) => (
          <li key={invitation.id} className="flex items-center justify-between gap-2 py-2">
            <span>{invitation.recipientName}</span>
            <button className={actionClass} type="button" disabled={revoke.isPending}
              aria-label={`Revoke invitation for ${invitation.recipientName}`}
              onClick={() => revoke.mutate(invitation.id)}>Revoke invitation</button>
          </li>
        ))}
      </ul>
      {revoke.isError && <p role="alert">{revoke.error.message}</p>}
    </>
  );
}

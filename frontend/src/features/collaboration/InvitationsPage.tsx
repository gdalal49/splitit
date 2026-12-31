import { useRef } from 'react';
import { Link } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import {
  acceptGroupInvitation, declineGroupInvitation, listInvitations, acceptGuestClaim, declineGuestClaim, previewGuestClaim,
} from '../../shared/api/generated/sdk.gen';
import { csrfHeaders, options, requireData, requireNoContent } from '../../shared/api/session';
import { SkeletonRows } from '../../app/Skeleton';
import { actionClass, QueryFailure, useWorkspaceAction, workspaceKey } from './workspace';

export function InvitationsPage({ accountId, claimToken, dismissClaim, onClaimDecided }: {
  accountId: string; claimToken: string | null; dismissClaim: () => void; onClaimDecided?: () => void;
}) {
  const responseStatus = useRef<HTMLParagraphElement>(null);
  const inbox = useQuery({
    queryKey: workspaceKey(accountId, 'invitations'),
    queryFn: async ({ signal }) => requireData(await listInvitations({ ...options, signal })),
    retry: false,
  });
  const respond = useWorkspaceAction(
    accountId,
    async ({ invitationId, accept }: { invitationId: string; accept: boolean }) => {
      const action = accept ? acceptGroupInvitation : declineGroupInvitation;
      requireNoContent(await action({ ...options, path: { invitationId }, headers: await csrfHeaders() }));
    },
    [['invitations'], ['groups'], ['dashboard'], ['activity'], ['notifications']],
  );

  function respondTo(invitationId: string, accept: boolean) {
    respond.mutate({ invitationId, accept }, {
      onSuccess: () => requestAnimationFrame(() => responseStatus.current?.focus()),
    });
  }

  return (
    <section className="workspace-page feed-page" aria-labelledby="invitations-title">
      <h2 id="invitations-title" className="workspace-title">Invitations</h2>
      <div className="workspace-panel record-list">
      {claimToken && <GuestClaim accountId={accountId} token={claimToken} dismiss={dismissClaim} onDecided={onClaimDecided} />}
      {inbox.isPending && <SkeletonRows label="Loading invitations…" count={3} />}
      {inbox.isError && <QueryFailure error={inbox.error} retry={() => void inbox.refetch()} />}
      {inbox.data?.length === 0 && <p className="record-empty">No pending invitations.</p>}
      <ul className="divide-y divide-neutral-200">
        {inbox.data?.map((invitation) => (
          <li key={invitation.id} className="flex flex-wrap items-center justify-between gap-2 py-3">
            <span>{invitation.groupName} · Invited by {invitation.inviterName}</span>
            <div className="workspace-action-row w-full sm:w-auto">
              <button className={`${actionClass} primary-action`} type="button" disabled={respond.isPending}
                aria-label={`Accept invitation to ${invitation.groupName}`}
                onClick={() => respondTo(invitation.id, true)}>Accept</button>
              <button className={actionClass} type="button" disabled={respond.isPending}
                aria-label={`Decline invitation to ${invitation.groupName}`}
                onClick={() => respondTo(invitation.id, false)}>Decline</button>
            </div>
          </li>
        ))}
      </ul>
      {respond.isPending && <p role="status">{respond.variables.accept ? 'Accepting invitation…' : 'Declining invitation…'}</p>}
      {respond.isSuccess && <p role="status" ref={responseStatus} tabIndex={-1}>{respond.variables.accept
        ? <>Invitation accepted. <Link className="underline" to="/groups">Open Groups</Link>.</> : 'Invitation declined.'}</p>}
      {respond.isError && <p role="alert">{respond.error.message}</p>}
      </div>
    </section>
  );
}

function GuestClaim({ accountId, token, dismiss, onDecided }: {
  accountId: string; token: string; dismiss: () => void; onDecided?: () => void;
}) {
  const preview = useQuery({
    queryKey: workspaceKey(accountId, 'guest-claim-preview'),
    queryFn: async ({ signal }) => requireData(await previewGuestClaim({ ...options, signal, body: { token },
      headers: await csrfHeaders() })),
    retry: false,
    gcTime: 0,
  });
  const respond = useWorkspaceAction(
    accountId,
    async (accept: boolean) => {
      const action = accept ? acceptGuestClaim : declineGuestClaim;
      requireNoContent(await action({ ...options, body: { token }, headers: await csrfHeaders() }));
    },
    [['invitations'], ['groups'], ['dashboard'], ['activity'], ['notifications'], ['guest-claim-preview']],
  );

  return (
    <section aria-labelledby="claim-title" className="review-panel surface-stack">
      <h3 id="claim-title" className="font-semibold">Guest claim</h3>
      {!respond.isSuccess && preview.isPending && <p role="status">Checking your claim link…</p>}
      {!respond.isSuccess && preview.isError && <QueryFailure error={preview.error} retry={() => void preview.refetch()} />}
      {!respond.isSuccess && !preview.isError && preview.data && (
        <>
          <p>{preview.data.groupName} · Invited by {preview.data.inviterName}</p>
          <div className="workspace-action-row">
            <button className={`${actionClass} primary-action`} type="button" disabled={respond.isPending}
              onClick={() => respond.mutate(true, { onSuccess: onDecided })}>Accept guest claim</button>
            <button className={actionClass} type="button" disabled={respond.isPending}
              onClick={() => respond.mutate(false, { onSuccess: onDecided })}>Decline guest claim</button>
          </div>
        </>
      )}
      {respond.isSuccess && <p role="status">{respond.variables ? 'Guest claim accepted. Open Groups to view it.' : 'Guest claim declined.'}</p>}
      {respond.isError && <p role="alert">{respond.error.message}</p>}
      <button className={actionClass} type="button" disabled={respond.isPending} onClick={dismiss}>Dismiss claim link</button>
    </section>
  );
}

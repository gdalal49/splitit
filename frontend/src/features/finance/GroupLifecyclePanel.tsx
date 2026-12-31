import { useEffect, useId, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useNavigate } from 'react-router';
import { getGroupEligibility, leaveGroup, removeGroupParticipant, setGroupArchived } from '../../shared/api/generated/sdk.gen';
import type { GroupDetail } from '../../shared/api/generated/types.gen';
import { csrfHeaders, options, requireData, requireNoContent } from '../../shared/api/session';
import { Skeleton } from '../../app/Skeleton';
import { WorkspaceIcon } from '../../app/WorkspaceIcon';
import { actionClass, QueryFailure, useWorkspaceAction, workspaceKey } from '../collaboration/workspace';

type Action = { kind: 'leave' } | { kind: 'archive'; archived: boolean } | { kind: 'remove'; participantId: string };

export function GroupLifecyclePanel({ accountId, detail }: { accountId: string; detail: GroupDetail }) {
  const group = detail.group;
  const navigate = useNavigate();
  const [confirmRemove, setConfirmRemove] = useState<{ id: string; name: string } | null>(null);
  const path = { groupId: group.id };
  const eligibility = useQuery({
    queryKey: workspaceKey(accountId, 'group-eligibility', group.id),
    retry: false,
    queryFn: async ({ signal }) => requireData(await getGroupEligibility({ ...options, signal, path })),
  });
  const change = useWorkspaceAction(
    accountId,
    async (action: Action) => {
      const request = { ...options, path, headers: await csrfHeaders() };
      switch (action.kind) {
        case 'leave':
          requireNoContent(await leaveGroup(request));
          void navigate('/groups', { replace: true });
          break;
        case 'archive':
          requireNoContent(await setGroupArchived({ ...request, body: { archived: action.archived } }));
          break;
        case 'remove':
          requireNoContent(await removeGroupParticipant({ ...request, path: { ...path, participantId: action.participantId } }));
          setConfirmRemove(null);
          break;
      }
    },
    [
      ['group', group.id],
      ['group-eligibility', group.id],
      ['groups'],
      ['balances', 'group', group.id],
      ['expense-context', 'group', group.id],
      ['dashboard'],
      ['activity'],
    ],
  );
  if (eligibility.isError) return <QueryFailure error={eligibility.error} retry={() => void eligibility.refetch()} />;
  if (eligibility.isPending) return <Skeleton label="Checking group eligibility…" lines={3} />;
  const { leaveBlockers, archiveBlockers, canRestore } = eligibility.data;
  return (
    <section aria-labelledby="group-lifecycle-title" className="space-y-4">
      <h3 id="group-lifecycle-title" className="panel-title">Group membership and archive</h3>
      {group.archived ? (
        <div className="surface-stack">
          <p className="status-note">This group is archived. Its financial records are read-only.</p>
          {canRestore && (
            <button className={`${actionClass} primary-action mobile-wide-action`} type="button" disabled={change.isPending}
              onClick={() => change.mutate({ kind: 'archive', archived: false })}>
              Restore archived group
            </button>
          )}
        </div>
      ) : (
        <div className="surface-stack">
          <div className="workspace-action-row">
            <button className={actionClass} type="button" disabled={change.isPending || leaveBlockers.length > 0}
              onClick={() => change.mutate({ kind: 'leave' })}>Leave group</button>
            {group.role === 'ADMIN' && (
              <button className={actionClass} type="button" disabled={change.isPending || archiveBlockers.length > 0}
                onClick={() => change.mutate({ kind: 'archive', archived: true })}>Archive group</button>
            )}
          </div>
          {leaveBlockers.length > 0 && <ul className="status-note" aria-label="Leaving blocked">{leaveBlockers.map((reason) => <li key={reason}>{reason}</li>)}</ul>}
          {group.role === 'ADMIN' && archiveBlockers.length > 0 && (
            <ul className="status-note" aria-label="Archiving blocked">{archiveBlockers.map((reason) => <li key={reason}>{reason}</li>)}</ul>
          )}
          {group.role === 'ADMIN' && (
            <details className="border-t border-neutral-200 pt-3">
              <summary className="cursor-pointer font-semibold">Remove a participant</summary>
              <ul className="divide-y divide-neutral-200 pt-2">
                {detail.participants.filter((person) => person.active).map((person) => (
                  <li key={person.id} className="workspace-row">
                    <span>{person.displayName}</span>
                    <button className={actionClass} type="button" disabled={change.isPending}
                      onClick={() => setConfirmRemove({ id: person.id, name: person.displayName })}>
                      Remove {person.displayName}
                    </button>
                  </li>
                ))}
              </ul>
            </details>
          )}
        </div>
      )}
      {change.isPending && <p role="status">Updating group membership…</p>}
      {change.isError && <p role="alert">{change.error.message}</p>}
      {confirmRemove && (
        <ConfirmRemoveDialog
          name={confirmRemove.name}
          pending={change.isPending}
          onCancel={() => setConfirmRemove(null)}
          onConfirm={() => change.mutate({ kind: 'remove', participantId: confirmRemove.id })}
        />
      )}
    </section>
  );
}

function ConfirmRemoveDialog({ name, pending, onCancel, onConfirm }: {
  name: string; pending: boolean; onCancel: () => void; onConfirm: () => void;
}) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  useEffect(() => {
    const dialog = dialogRef.current;
    if (dialog && !dialog.open) dialog.showModal();
    return () => {
      if (dialog?.open) dialog.close();
    };
  }, []);
  return (
    <dialog ref={dialogRef} className="app-modal" aria-labelledby={titleId}
      onCancel={(event) => { event.preventDefault(); if (!pending) onCancel(); }}
      onClick={(event) => { if (event.target === dialogRef.current && !pending) onCancel(); }}>
      <div className="app-modal-body">
        <header className="app-modal-header">
          <h4 id={titleId} className="panel-title">Remove {name}?</h4>
          <button type="button" className="dashboard-close" aria-label="Close confirmation dialog" disabled={pending} onClick={onCancel}>
            <WorkspaceIcon name="close" />
          </button>
        </header>
        <p>Their past expenses and settlement history stay intact, and they will no longer be able to add new records to this group.</p>
        <div className="workspace-action-row modal-actions">
          <button type="button" className={actionClass} disabled={pending} onClick={onCancel}>Cancel</button>
          <button type="button" className={`${actionClass} danger-action`} disabled={pending} onClick={onConfirm}>
            {pending ? 'Removing…' : `Remove ${name}`}
          </button>
        </div>
      </div>
    </dialog>
  );
}

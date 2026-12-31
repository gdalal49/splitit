import { useQuery } from '@tanstack/react-query';
import { useEffect, useId, useRef, useState } from 'react';
import { Link } from 'react-router';
import {
  acceptFriendRequest, declineFriendRequest, listDirectExpenseContexts, listFriends, removeFriend, sendFriendRequest,
} from '../../shared/api/generated/sdk.gen';
import { csrfHeaders, options, requireData, requireNoContent } from '../../shared/api/session';
import { actionClass, QueryFailure, useWorkspaceAction, workspaceKey } from './workspace';
import { AccountLookup } from './AccountLookup';
import type { Person } from '../../shared/api/generated/types.gen';
import { Skeleton, SkeletonRows } from '../../app/Skeleton';
import { Toast } from '../../app/Toast';
import { WorkspaceIcon } from '../../app/WorkspaceIcon';
import { LedgerMark } from '../../app/LedgerMark';

export function FriendsPage({ accountId }: { accountId: string }) {
  const [finding, setFinding] = useState(false);
  const [confirmRemove, setConfirmRemove] = useState<Person | null>(null);
  const [toast, setToast] = useState<string | null>(null);
  const finder = useRef<HTMLDialogElement>(null);
  const friends = useQuery({
    queryKey: workspaceKey(accountId, 'friends'),
    queryFn: async ({ signal }) => requireData(await listFriends({ ...options, signal })),
    retry: false,
  });
  const direct = useQuery({
    queryKey: workspaceKey(accountId, 'direct-expense-contexts'),
    queryFn: async ({ signal }) => requireData(await listDirectExpenseContexts({ ...options, signal })),
    retry: false,
  });
  const readOnly = direct.data?.filter((book) => !book.canWrite) ?? [];
  const respond = useWorkspaceAction(
    accountId,
    async ({ requestId, accept }: { requestId: string; accept: boolean }) => {
      const request = accept ? acceptFriendRequest : declineFriendRequest;
      requireNoContent(await request({ ...options, path: { requestId }, headers: await csrfHeaders() }));
    },
    [['friends'], ['direct-expense-contexts'], ['dashboard']],
  );
  const unfriend = useWorkspaceAction(
    accountId,
    async (friend: Person) => {
      requireNoContent(await removeFriend({ ...options, path: { friendId: friend.id }, headers: await csrfHeaders() }));
      return friend;
    },
    [['friends'], ['direct-expense-contexts'], ['dashboard']],
  );

  return (
    <section className="workspace-page friends-directory" aria-labelledby="friends-title">
      {toast && <Toast message={toast} onDismiss={() => setToast(null)} />}
      <header className="section-toolbar">
        <h2 id="friends-title" className="workspace-title">Friends</h2>
        <button className={`${actionClass} primary-action`} type="button" onClick={() => {
          setFinding(true);
          finder.current?.showModal();
        }}><WorkspaceIcon name="plus" />Find a friend</button>
      </header>
      <dialog ref={finder} onClose={() => setFinding(false)} className="dashboard-picker" aria-labelledby="friends-find-title">
        <div className="dashboard-picker-content workspace-form">
          <header className="dashboard-section-heading">
            <h3 id="friends-find-title" className="panel-title">Find a friend</h3>
            <button className="dashboard-close" type="button" aria-label="Close friend search"
              onClick={() => finder.current?.close()}><WorkspaceIcon name="close" /></button>
          </header>
          {finding && <AccountLookup accountId={accountId} actionLabel="Send friend request" success="Friend request sent."
            invalidate={[['friends'], ['dashboard']]}
            submitAccount={async (recipient) => {
              requireNoContent(await sendFriendRequest({ ...options, body: { accountId: recipient }, headers: await csrfHeaders() }));
            }} />}
        </div>
      </dialog>
      {friends.isPending && <div className="workspace-panel"><SkeletonRows label="Loading friends…" count={4} /></div>}
      {friends.isError && <QueryFailure error={friends.error} retry={() => void friends.refetch()} />}
      {friends.data && (
        <>
          {friends.data.friends.length > 0 ? <FriendList people={friends.data.friends} onRemove={setConfirmRemove} />
            : <p className="record-empty">No friends yet. Use Find a friend to send a request.</p>}
          {friends.data.requests.length > 0 &&
          <section aria-labelledby="friend-requests-title" className="workspace-panel space-y-2">
            <h3 id="friend-requests-title" className="font-semibold">Friend requests</h3>
            <ul className="divide-y divide-neutral-200">
              {friends.data.requests.map((request) => (
                <li key={request.id} className="flex flex-wrap items-center justify-between gap-2 py-3">
                  <span>{request.person.displayName} {request.person.username && `@${request.person.username}`}</span>
                  {request.incoming ? (
                    <div className="workspace-action-row w-full sm:w-auto">
                      <button className={`${actionClass} primary-action`} type="button" disabled={respond.isPending}
                        aria-label={`Accept friend request from ${request.person.displayName}`}
                        onClick={() => respond.mutate({ requestId: request.id, accept: true })}>Accept</button>
                      <button className={actionClass} type="button" disabled={respond.isPending}
                        aria-label={`Decline friend request from ${request.person.displayName}`}
                        onClick={() => respond.mutate({ requestId: request.id, accept: false })}>Decline</button>
                    </div>
                  ) : <span>Sent</span>}
                </li>
              ))}
            </ul>
            {respond.isError && <p role="alert">{respond.error.message}</p>}
          </section>}
        </>
      )}
      {unfriend.isError && <p role="alert">{unfriend.error.message}</p>}
      {direct.isPending && <Skeleton label="Loading direct expense history…" lines={2} />}
      {direct.isError && <QueryFailure error={direct.error} retry={() => void direct.refetch()} />}
      {readOnly.length > 0 && (
        <section aria-labelledby="direct-history-title" className="workspace-panel space-y-2">
          <h3 id="direct-history-title" className="font-semibold">Read-only expense history</h3>
          <ul className="divide-y divide-neutral-200">{readOnly.map((book) => <li key={book.friend.id} className="py-2">
            <Link className="record-link" to={`/friends/${book.friend.id}/expenses`}>{book.friend.displayName} · {book.baseCurrency}</Link>
          </li>)}</ul>
        </section>
      )}
      {confirmRemove && (
        <ConfirmUnfriendDialog
          person={confirmRemove}
          pending={unfriend.isPending}
          onCancel={() => setConfirmRemove(null)}
          onConfirm={() => unfriend.mutate(confirmRemove, {
            onSuccess: (removed) => {
              setConfirmRemove(null);
              setToast(`Removed ${removed.displayName} from friends.`);
            },
          })}
        />
      )}
    </section>
  );
}

function FriendList({ people, onRemove }: { people: Person[]; onRemove: (person: Person) => void }) {
  return <ul className="friends-list">
    {people.map((person) => (
      <li key={person.id} className="friends-item">
        <Link className="friends-row" to={`/friends/${person.id}/expenses`}
          aria-label={`Expenses with ${person.displayName}`}>
          <LedgerMark name={person.displayName} />
          <span className="friends-name"><strong>{person.displayName}</strong>
            {person.username && <small>@{person.username}</small>}</span>
          <WorkspaceIcon name="next" />
        </Link>
        <button className={actionClass + ' quick-read-btn friends-remove-btn'} type="button"
          aria-label={`Remove friend ${person.displayName}`}
          onClick={() => onRemove(person)}>Remove</button>
      </li>
    ))}
  </ul>;
}

function ConfirmUnfriendDialog({ person, pending, onCancel, onConfirm }: {
  person: Person; pending: boolean; onCancel: () => void; onConfirm: () => void;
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
          <h3 id={titleId} className="panel-title">Remove {person.displayName}?</h3>
          <button type="button" className="dashboard-close" aria-label="Close confirmation dialog" disabled={pending} onClick={onCancel}>
            <WorkspaceIcon name="close" />
          </button>
        </header>
        <p>Any existing direct expense history stays read-only, and you can send a new friend request later.</p>
        <div className="workspace-action-row modal-actions">
          <button type="button" className={actionClass} disabled={pending} onClick={onCancel}>Cancel</button>
          <button type="button" className={`${actionClass} danger-action`} disabled={pending} onClick={onConfirm}>
            {pending ? 'Removing…' : 'Remove friend'}
          </button>
        </div>
      </div>
    </dialog>
  );
}

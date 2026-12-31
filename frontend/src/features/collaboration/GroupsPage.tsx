import { useQuery } from '@tanstack/react-query';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router';
import { createGroup, getGroup, listGroups, setGroupRole, setGroupSimplification } from '../../shared/api/generated/sdk.gen';
import type { CreateGroup, GroupListEntry, GroupSummary } from '../../shared/api/generated/types.gen';
import { csrfHeaders, options, requireData, requireNoContent } from '../../shared/api/session';
import { GroupInvitations, GuestClaimLink, GuestForm } from './GroupInvitations';
import { LedgerHeader } from './LedgerNav';
import { LedgerMark } from '../../app/LedgerMark';
import { Skeleton, SkeletonRows } from '../../app/Skeleton';
import { WorkspaceIcon } from '../../app/WorkspaceIcon';
import { asDecimal } from '../expenses/expense-preview';
import { loadBalances } from '../finance/finance-api';
import { GroupLifecyclePanel } from '../finance/GroupLifecyclePanel';
import { getCurrencyOptions, detectDeviceDefaults } from '../identity/locale-defaults';
import { SearchableSelect } from '../identity/SearchableSelect';
import { actionClass, fieldClass, QueryFailure, useWorkspaceAction, workspaceKey } from './workspace';

const directoryViews = {
  active: { title: 'Groups', empty: 'No active groups yet.' },
  archived: { title: 'Archived groups', empty: 'No archived groups.' },
} as const;

export function GroupsPage({ accountId, defaultCurrency = null }: { accountId: string; defaultCurrency?: string | null }) {
  const [params] = useSearchParams();
  const requestedView = params.get('view');
  const view = requestedView === 'archived' ? 'archived' : 'active';
  const menu = useRef<HTMLDetailsElement>(null);
  const [creating, setCreating] = useState(false);
  const groups = useQuery({
    queryKey: workspaceKey(accountId, 'groups'),
    queryFn: async ({ signal }) => requireData(await listGroups({ ...options, signal })),
    retry: false,
  });
  const visible = groups.data?.filter((group) => group.archived === (view === 'archived')) ?? [];

  return (
    <section className="workspace-page group-directory" aria-labelledby="groups-title">
      {view !== 'active' && <Link className="ledger-back" to="/groups">Back to groups</Link>}
      <header className="group-directory-heading">
        <h2 id="groups-title" className="workspace-title">{directoryViews[view].title}</h2>
        <div className="group-directory-actions">
          <button className={`${actionClass} primary-action`} type="button" onClick={() => setCreating(true)}>
            <WorkspaceIcon name="plus" />New group
          </button>
          <details ref={menu} className="group-directory-menu"
            onBlur={(event) => {
              if (!event.currentTarget.contains(event.relatedTarget)) event.currentTarget.open = false;
            }}
            onKeyDown={(event) => {
              if (event.key === 'Escape' && event.currentTarget.open) {
                event.currentTarget.open = false;
                event.currentTarget.querySelector('summary')?.focus();
              }
            }}>
            <summary className={actionClass} aria-label="Group management"><WorkspaceIcon name="more" /></summary>
            <nav aria-label="Group management">
              <Link to="/groups?view=archived" aria-current={view === 'archived' ? 'page' : undefined}
                onClick={() => { if (menu.current) menu.current.open = false; }}>Archived groups</Link>
            </nav>
          </details>
        </div>
      </header>
      {groups.isPending && <div className="workspace-panel"><SkeletonRows label="Loading groups…" count={4} /></div>}
      {groups.isError && <QueryFailure error={groups.error} retry={() => void groups.refetch()} />}
      {groups.isSuccess && <GroupDirectoryList key={view} groups={visible} empty={directoryViews[view].empty} />}
      {creating && (
        <CreateGroupDialog accountId={accountId} defaultCurrency={defaultCurrency} close={() => setCreating(false)} />
      )}
    </section>
  );
}

function CreateGroupDialog({ accountId, defaultCurrency, close }: {
  accountId: string; defaultCurrency: string | null; close: () => void;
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
      onCancel={(event) => { event.preventDefault(); close(); }}
      onClick={(event) => { if (event.target === dialogRef.current) close(); }}>
      <div className="app-modal-body">
        <header className="app-modal-header">
          <h3 id={titleId} className="panel-title">Create a group</h3>
          <button type="button" className="dashboard-close" aria-label="Close create group dialog" onClick={close}>
            <WorkspaceIcon name="close" />
          </button>
        </header>
        <CreateGroupForm accountId={accountId} defaultCurrency={defaultCurrency} onCancel={close} />
      </div>
    </dialog>
  );
}

function CreateGroupForm({ accountId, defaultCurrency, onCancel }: {
  accountId: string; defaultCurrency: string | null; onCancel?: () => void;
}) {
  const navigate = useNavigate();
  const [name, setName] = useState('');
  const [currency, setCurrency] = useState(() => defaultCurrency || detectDeviceDefaults().currency);
  const [currencies] = useState(getCurrencyOptions);
  const create = useWorkspaceAction(
    accountId,
    async (body: CreateGroup) => requireData(await createGroup({ ...options, body, headers: await csrfHeaders() })),
    [['groups'], ['dashboard'], ['activity']],
  );

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!name.trim() || !currency.trim()) return;
    create.mutate({ name: name.trim(), baseCurrency: currency.trim().toUpperCase() }, {
      onSuccess: (group) => void navigate(`/groups/${group.id}`),
    });
  }

  return (
    <form className="space-y-4 workspace-form" onSubmit={submit}>
      <label className="block">Group name
        <input className={fieldClass} name="name" required maxLength={100}
          placeholder="e.g. Goa trip, Apartment 4B" value={name}
          onChange={(event) => setName(event.target.value)} />
      </label>
      <div>
        <SearchableSelect
          label="Base currency"
          value={currency}
          options={currencies}
          required
          placeholder="Search currency (e.g. INR, Rupee)"
          autoCapitalize="characters"
          normalizeQuery={(raw) => raw}
          onChange={(value) => setCurrency(value)}
        />
        <p className="mt-1 text-sm text-neutral-600">Search by three-letter code or currency name.</p>
      </div>
      <div className={`workspace-action-row${onCancel ? ' modal-actions' : ''}`}>
        {onCancel && (
          <button className={actionClass} type="button" disabled={create.isPending} onClick={onCancel}>Cancel</button>
        )}
        <button className={`${actionClass} primary-action${onCancel ? '' : ' ledger-wide-action'}`} disabled={create.isPending} type="submit">
          <WorkspaceIcon name="plus" />{create.isPending ? 'Creating group…' : 'Create group'}
        </button>
      </div>
      {create.isError && <p role="alert">{create.error.message}</p>}
    </form>
  );
}

function GroupDirectoryList({ groups, empty }: { groups: GroupListEntry[]; empty: string }) {
  const [search, setSearch] = useState('');
  const canSearch = groups.length >= 6;
  const term = canSearch ? search.trim().toLocaleLowerCase() : '';
  const matching = groups.filter((group) => group.name.toLocaleLowerCase().includes(term));
  if (!groups.length) return <p className="record-empty" role="status">{empty}</p>;
  return <>
    {canSearch && <input type="search" className={`${fieldClass} group-directory-search`}
      aria-label="Search groups" placeholder="Search groups" value={search} onChange={(event) => setSearch(event.target.value)} />}
    {matching.length > 0 ? <GroupList groups={matching} />
      : <p className="record-empty" role="status">No groups match your search.</p>}
  </>;
}

export function CreateGroupPage({ accountId, defaultCurrency }: { accountId: string; defaultCurrency: string | null }) {
  return <section className="workspace-page feed-page create-group-page" aria-labelledby="create-group-title">
    <Link className="ledger-back" to="/groups"><span aria-hidden="true">‹</span> Back to groups</Link>
    <h2 id="create-group-title" className="workspace-title">Create a group</h2>
    <div className="workspace-panel">
      <CreateGroupForm accountId={accountId} defaultCurrency={defaultCurrency} />
    </div>
  </section>;
}

function GroupList({ groups }: { groups: GroupListEntry[] }) {
  return <ul className="group-directory-list">{groups.map((group) => (
    <li key={group.id}>
      <Link className="group-directory-row" to={`/groups/${group.id}/expenses`}>
        <LedgerMark name={group.name} groupId={group.id} />
        <span className="dashboard-ledger-name">
          <strong>{group.name}</strong>
          <small>{group.memberCount === undefined ? group.baseCurrency : `${group.memberCount} ${group.memberCount === 1 ? 'member' : 'members'}`}</small>
        </span>
        <GroupBalance group={group} />
        <WorkspaceIcon name="next" />
      </Link>
    </li>
  ))}</ul>;
}

function GroupBalance({ group }: { group: GroupListEntry }) {
  if (group.netAmountMinor === undefined || group.minorUnits === undefined) {
    return <span className="group-directory-balance">Balance unavailable</span>;
  }
  if (group.settlementStatus === 'SETTLED') {
    return <span className="group-directory-balance">Settled</span>;
  }
  const net = BigInt(group.netAmountMinor);
  const owe = net < 0n;
  const pending = group.settlementStatus === 'PENDING';
  return <span className="group-directory-balance" data-direction={net === 0n ? undefined : owe ? 'owe' : 'owed'}>
    {net !== 0n && <>
      <small>{owe ? 'You owe' : 'You’re owed'}</small>
      <strong>{group.baseCurrency} {asDecimal(String(owe ? -net : net), group.minorUnits)}</strong>
    </>}
    {pending ? <small>Pending confirmation</small> : net === 0n && <small>Group unsettled</small>}
  </span>;
}

function roleName(role: GroupSummary['role'] | null) {
  return role === 'ADMIN' ? 'Admin' : role === 'MEMBER' ? 'Member' : 'Guest';
}

export function GroupDetailPage({ accountId }: { accountId: string }) {
  const { groupId = '' } = useParams();
  return <GroupDetail key={groupId} accountId={accountId} groupId={groupId} />;
}

function GroupDetail({ accountId, groupId }: { accountId: string; groupId: string }) {
  const [params] = useSearchParams();
  const manage = params.get('manage');
  const isMembers = manage === 'members';
  const isSharing = manage === 'invitations';
  const isLifecycle = manage === 'membership';
  const isSimplification = manage === 'simplification';
  const root = `/groups/${groupId}`;
  const detail = useQuery({
    queryKey: workspaceKey(accountId, 'group', groupId),
    queryFn: async ({ signal }) => requireData(await getGroup({ ...options, path: { groupId }, signal })),
    retry: false,
  });
  const role = useWorkspaceAction(
    accountId,
    async ({ participantId, role }: { participantId: string; role: GroupSummary['role'] }) => {
      requireNoContent(await setGroupRole({ ...options, path: { groupId, participantId }, body: { role }, headers: await csrfHeaders() }));
    },
    [['group', groupId], ['balances', 'group', groupId], ['activity'], ['notifications']],
  );

  if (detail.isPending) return <section className="workspace-page"><div className="workspace-panel"><SkeletonRows label="Loading group…" count={3} /></div></section>;
  if (detail.isError) return <div className="mt-8 space-y-3"><Link className={actionClass} to="/groups">Back to groups</Link>
    <QueryFailure error={detail.error} retry={() => void detail.refetch()} /></div>;
  const group = detail.data.group;
  const admin = group.role === 'ADMIN';
  const canChangeSimplification = admin && !group.archived;
  const showSimplification = isSimplification && canChangeSimplification;
  const adminCount = detail.data.participants.filter((participant) => participant.active && participant.role === 'ADMIN').length;
  return (
    <section className="workspace-page" aria-labelledby="group-title">
      <LedgerHeader id="group-title" name={group.name} context={{ kind: 'group', id: groupId }}
        meta={`${group.baseCurrency} · ${roleName(group.role)}${group.archived ? ' · Archived' : ''}`}
        back={isMembers || (isSharing && !group.archived) || isLifecycle || showSimplification ? { to: root, label: 'Back to group details' }
          : { to: `${root}/expenses`, label: 'Back to group overview' }} />
      {group.archived && <p className="status-note">Archived group. Its expenses and payments are read-only.</p>}
      {!isMembers && !isLifecycle && !showSimplification && (!isSharing || group.archived) && <section className="group-management-list" aria-labelledby="group-management-heading">
        <h3 id="group-management-heading" className="panel-title">Group details</h3>
        <Link className="workspace-panel settings-destination" to="?manage=members">
          <span className="settings-glyph"><WorkspaceIcon name="friends" /></span>
          <span><strong>Members</strong><small>{detail.data.participants.filter((person) => person.active).length} active</small></span>
          <WorkspaceIcon name="next" />
        </Link>
        {!group.archived && <Link className="workspace-panel settings-destination" to="?manage=invitations">
          <span className="settings-glyph"><WorkspaceIcon name="inbox" /></span>
          <span><strong>Invitations and guests</strong><small>Invite someone or add a guest.</small></span>
          <WorkspaceIcon name="next" />
        </Link>}
        {canChangeSimplification && <Link className="workspace-panel settings-destination" to="?manage=simplification">
          <span className="settings-glyph"><WorkspaceIcon name="activity" /></span>
          <span><strong>Payment simplification</strong><small>Change the group’s settlement setting.</small></span>
          <WorkspaceIcon name="next" />
        </Link>}
        <Link className="workspace-panel settings-destination" to="?manage=membership">
          <span className="settings-glyph"><WorkspaceIcon name="groups" /></span>
          <span><strong>Membership and archive</strong><small>Manage leaving, archiving, or restoring.</small></span>
          <WorkspaceIcon name="next" />
        </Link>
      </section>}
      {isMembers && <section aria-labelledby="participants-title" className="workspace-panel group-management-panel">
        <h3 id="participants-title" className="panel-title">Participants</h3>
        <ul className="divide-y divide-neutral-200">
          {detail.data.participants.map((person) => (
            <li key={person.id} className="workspace-row">
              <div className="person-label">
                <LedgerMark name={person.displayName} />
                <div><strong>{person.displayName}</strong><small>{person.active ? roleName(person.role) : 'Departed'}</small></div>
              </div>
              {!group.archived && person.active && admin && person.role !== null && (adminCount > 1 || person.role !== 'ADMIN') && (
                <button className={actionClass} type="button" disabled={role.isPending}
                  onClick={() => role.mutate({ participantId: person.id, role: person.role === 'ADMIN' ? 'MEMBER' : 'ADMIN' })}>
                  Make {person.displayName} {person.role === 'ADMIN' ? 'a member' : 'an admin'}
                </button>
              )}
              {!group.archived && person.active && admin && person.role === null && (
                <GuestClaimLink accountId={accountId} groupId={groupId} guestId={person.id} guestName={person.displayName} />
              )}
            </li>
          ))}
        </ul>
        {role.isError && <p role="alert">{role.error.message}</p>}
      </section>}
      {isSharing && !group.archived && <section className="workspace-panel workspace-form surface-stack group-management-panel" aria-labelledby="group-sharing-title">
        <h3 id="group-sharing-title" className="panel-title">Invitations and guests</h3>
        <GroupInvitations accountId={accountId} groupId={groupId} admin={admin} />
        <GuestForm accountId={accountId} groupId={groupId} />
      </section>}
      {showSimplification && <GroupSimplification accountId={accountId} groupId={groupId} />}
      {isLifecycle && <div className="workspace-panel surface-stack group-management-panel">
        <GroupLifecyclePanel accountId={accountId} detail={detail.data} />
      </div>}
    </section>
  );
}


function GroupSimplification({ accountId, groupId }: { accountId: string; groupId: string }) {
  const balances = useQuery({
    queryKey: workspaceKey(accountId, 'balances', 'group', groupId),
    queryFn: ({ signal }) => loadBalances({ kind: 'group', id: groupId }, signal),
    retry: false,
  });
  const change = useWorkspaceAction(
    accountId,
    async (enabled: boolean) => {
      requireNoContent(await setGroupSimplification({ ...options, path: { groupId },
        body: { enabled }, headers: await csrfHeaders() }));
    },
    [['balances', 'group', groupId], ['activity']],
  );
  return <section className="workspace-panel surface-stack group-management-panel" aria-labelledby="group-simplification-heading">
    <h3 id="group-simplification-heading" className="panel-title">Payment simplification</h3>
    {balances.isPending && <Skeleton label="Loading setting…" lines={2} />}
    {balances.isError && <QueryFailure error={balances.error} retry={() => void balances.refetch()} />}
    {balances.data && <label className="settings-toggle-row">
      <span><strong id="group-simplification-label">Simplify payments</strong>
        <small id="group-simplification-help">Allows simplified payment suggestions for this group.</small></span>
      <input type="checkbox" className="settings-toggle" checked={balances.data.simplified}
        disabled={change.isPending || !balances.data.admin || !balances.data.writable}
        aria-labelledby="group-simplification-label" aria-describedby="group-simplification-help"
        onChange={(event) => change.mutate(event.target.checked)} />
    </label>}
    {change.isPending && <p role="status">Saving setting…</p>}
    {change.isError && <p role="alert">{change.error.message}</p>}
  </section>;
}

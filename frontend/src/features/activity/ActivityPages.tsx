import { useId, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router';
import {
  getNotificationPreferences, listActivity, listNotifications, markNotificationRead, subscribeToPush,
  unsubscribeFromPush, updateNotificationPreferences,
} from '../../shared/api/generated/sdk.gen';
import type { ActivityEntry, NotificationPreferences, NotificationSettings } from '../../shared/api/generated/types.gen';
import { csrfHeaders, options, requireData, requireNoContent } from '../../shared/api/session';
import { Skeleton, SkeletonRows } from '../../app/Skeleton';
import { Toast } from '../../app/Toast';
import { WorkspaceIcon } from '../../app/WorkspaceIcon';
import { actionClass, QueryFailure, useWorkspaceAction, workspaceKey } from '../collaboration/workspace';

type ActivityFilter = 'ALL' | 'EXPENSE' | 'PAYMENT' | 'GROUP';
type InboxFilter = 'ALL' | 'UNREAD';

const descriptions: Record<string, string> = {
  EXPENSE_CREATED: 'Added an expense', EXPENSE_EDITED: 'Edited an expense',
  PAYMENT_RECORDED: 'Recorded a payment', CONFIRMED: 'Confirmed a payment', REJECTED: 'Rejected a payment',
  WITHDRAWN: 'Withdrew a payment report', REVERSAL_REQUESTED: 'Requested a reversal',
  REVERSAL_APPROVED: 'Approved a reversal', REVERSAL_REJECTED: 'Rejected a reversal',
  GROUP_CREATED: 'Created the group', MEMBER_JOINED: 'Joined the group', MEMBER_LEFT: 'Left the group',
  MEMBER_REMOVED: 'Removed a member', ROLE_CHANGED: 'Changed a member’s role', GUEST_ADDED: 'Added a guest',
  GUEST_CLAIMED: 'Linked a guest to an account', GROUP_ARCHIVED: 'Archived the group',
  GROUP_RESTORED: 'Restored the group', SIMPLIFICATION_ENABLED: 'Turned simplification on',
  SIMPLIFICATION_DISABLED: 'Turned simplification off',
};

function dateGroupLabel(iso: string, timeZone?: string) {
  const formatter = new Intl.DateTimeFormat('en-CA', { year: 'numeric', month: '2-digit', day: '2-digit', timeZone });
  const dayKey = formatter.format(new Date(iso));
  const now = new Date();
  const todayKey = formatter.format(now);
  const yesterday = new Date(now);
  yesterday.setDate(yesterday.getDate() - 1);
  const yesterdayKey = formatter.format(yesterday);
  if (dayKey === todayKey) return 'Today';
  if (dayKey === yesterdayKey) return 'Yesterday';
  return new Date(iso).toLocaleDateString(undefined, { dateStyle: 'medium', timeZone });
}

function groupByDate<T>(items: T[], getDate: (item: T) => string, timeZone?: string) {
  const groups: Array<{ label: string; items: T[] }> = [];
  for (const item of items) {
    const label = dateGroupLabel(getDate(item), timeZone);
    const last = groups.at(-1);
    if (last && last.label === label) last.items.push(item);
    else groups.push({ label, items: [item] });
  }
  return groups;
}

export function useInbox(accountId: string, cursor?: string) {
  return useQuery({
    queryKey: workspaceKey(accountId, 'notifications', cursor ?? ''),
    queryFn: async ({ signal }) => requireData(await listNotifications({ ...options, signal, query: { cursor } })),
    refetchInterval: cursor ? false : 30_000,
    refetchOnWindowFocus: true,
    retry: false,
  });
}

function usePagination() {
  const [pages, setPages] = useState<string[]>([]);
  return {
    cursor: pages.at(-1),
    next: (cursor: string) => setPages((previous) => [...previous, cursor]),
    previous: () => setPages((previous) => previous.slice(0, -1)),
  };
}

function PageButtons({ pages, next }: { pages: ReturnType<typeof usePagination>; next?: string }) {
  if (!pages.cursor && !next) return null;
  return <nav aria-label="Page navigation" className="flex flex-wrap gap-2">
    {pages.cursor && <button className={actionClass} type="button" onClick={pages.previous}>Newer</button>}
    {next && <button className={actionClass} type="button" onClick={() => pages.next(next)}>Older</button>}
  </nav>;
}

function ActivityItem({ entry, timeZone }: { entry: ActivityEntry; timeZone?: string }) {
  const detailId = useId();
  const action = entry.action === 'PAYMENT_RECORDED' && entry.source === 'PAYER' ? 'Reported a payment'
    : descriptions[entry.action] ?? 'Updated a record';
  const source = entry.selfConfirmed ? 'Admin self-confirmation on behalf of a guest'
    : entry.source === 'GUEST_LINK' ? 'Guest acknowledgement via private link'
      : entry.source === 'ADMIN' && entry.action !== 'PAYMENT_RECORDED' ? 'Admin acted on behalf of a guest'
        : entry.source === 'RECIPIENT' && entry.action === 'CONFIRMED' ? 'Recipient confirmed receipt' : null;
  const date = new Date(entry.occurredAt);
  return <div className="activity-entry">
    <span className="record-icon"><WorkspaceIcon name={entry.kind === 'PAYMENT' ? 'clock' : entry.kind === 'EXPENSE' ? 'receipt' : 'groups'} /></span>
    <div>
      <Link className="record-link font-semibold" to={entry.path} aria-describedby={detailId}>{action}{entry.subjectName && ` · ${entry.subjectName}`}</Link>
      <p id={detailId} className="text-sm text-slate-600">{entry.actorName} · {entry.contextName} ·{' '}
        <time dateTime={entry.occurredAt}>{date.toLocaleTimeString(undefined, { timeStyle: 'short', timeZone })}</time>
      </p>
      {entry.previousRole && entry.newRole && <p className="text-sm">{entry.previousRole} to {entry.newRole}</p>}
      {source && <p className="text-sm">{source}</p>}
    </div>
  </div>;
}

export function ActivityPage({ accountId, timeZone }: { accountId: string; timeZone?: string }) {
  const pages = usePagination();
  const [filter, setFilter] = useState<ActivityFilter>('ALL');
  const activity = useQuery({
    queryKey: workspaceKey(accountId, 'activity', pages.cursor ?? ''),
    queryFn: async ({ signal }) => requireData(await listActivity({ ...options, signal, query: { cursor: pages.cursor } })),
    retry: false,
  });

  const items = useMemo(() => activity.data?.items ?? [], [activity.data?.items]);
  const counts = useMemo(() => ({
    ALL: items.length,
    EXPENSE: items.filter((item) => item.kind === 'EXPENSE').length,
    PAYMENT: items.filter((item) => item.kind === 'PAYMENT').length,
    GROUP: items.filter((item) => item.kind !== 'EXPENSE' && item.kind !== 'PAYMENT').length,
  }), [items]);
  const filtered = useMemo(() => items.filter((item) => {
    if (filter === 'ALL') return true;
    if (filter === 'GROUP') return item.kind !== 'EXPENSE' && item.kind !== 'PAYMENT';
    return item.kind === filter;
  }), [items, filter]);
  const grouped = useMemo(() => groupByDate(filtered, (entry) => entry.occurredAt, timeZone), [filtered, timeZone]);

  const filterChips: Array<{ key: ActivityFilter; label: string }> = [
    { key: 'ALL', label: 'All' },
    { key: 'EXPENSE', label: 'Expenses' },
    { key: 'PAYMENT', label: 'Payments' },
    { key: 'GROUP', label: 'Group' },
  ];

  return <section className="workspace-page feed-page" aria-labelledby="activity-heading">
    <header className="section-toolbar">
      <h2 id="activity-heading" className="workspace-title">Activity</h2>
      {items.length > 0 && (
        <div className="filter-chips" role="group" aria-label="Filter activity">
          {filterChips.map((chip) => (
            <button key={chip.key} type="button" className="filter-chip"
              aria-pressed={filter === chip.key} onClick={() => setFilter(chip.key)}>
              {chip.label}
              <span className="filter-chip-count">{counts[chip.key]}</span>
            </button>
          ))}
        </div>
      )}
    </header>
    <div className="workspace-panel record-list">
      {activity.isPending && <SkeletonRows label="Loading activity…" count={4} />}
      {activity.isError && <QueryFailure error={activity.error} retry={() => void activity.refetch()} />}
      {activity.isSuccess && items.length === 0 && <p className="record-empty">No activity to show.</p>}
      {activity.isSuccess && items.length > 0 && filtered.length === 0 && (
        <p className="record-empty">No activity matches this filter.</p>
      )}
      {grouped.map((group) => (
        <section key={group.label} className="timeline-group" aria-label={group.label}>
          <h3 className="timeline-date">{group.label}</h3>
          <ul className="divide-y divide-neutral-200">
            {group.items.map((entry) => <li key={entry.id} className="py-3"><ActivityItem entry={entry} timeZone={timeZone} /></li>)}
          </ul>
        </section>
      ))}
      <PageButtons pages={pages} next={activity.data?.nextCursor} />
    </div>
  </section>;
}

export function NotificationsPage({ accountId, timeZone }: { accountId: string; timeZone?: string }) {
  const pages = usePagination();
  const [filter, setFilter] = useState<InboxFilter>('ALL');
  const inbox = useInbox(accountId, pages.cursor);
  const read = useWorkspaceAction(
    accountId,
    async (notificationId: string) => requireNoContent(
      await markNotificationRead({ ...options, path: { notificationId }, headers: await csrfHeaders() }),
    ),
    [['notifications']],
  );

  const items = useMemo(() => inbox.data?.items ?? [], [inbox.data?.items]);
  const unreadCount = useMemo(() => items.filter((entry) => !entry.read).length, [items]);
  const filtered = useMemo(() => (filter === 'UNREAD' ? items.filter((entry) => !entry.read) : items), [items, filter]);
  const grouped = useMemo(() => groupByDate(filtered, (entry) => entry.activity.occurredAt, timeZone), [filtered, timeZone]);

  return <section className="workspace-page feed-page" aria-labelledby="inbox-heading">
    <header className="section-toolbar">
      <h2 id="inbox-heading" className="workspace-title">Notifications</h2>
      <Link className="dashboard-link" to="/notification-preferences">Notification preferences</Link>
    </header>
    {items.length > 0 && (
      <div className="filter-chips" role="group" aria-label="Filter notifications">
        <button type="button" className="filter-chip" aria-pressed={filter === 'ALL'} onClick={() => setFilter('ALL')}>
          All <span className="filter-chip-count">{items.length}</span>
        </button>
        <button type="button" className="filter-chip" aria-pressed={filter === 'UNREAD'} onClick={() => setFilter('UNREAD')}>
          Unread <span className="filter-chip-count">{unreadCount}</span>
        </button>
      </div>
    )}
    <div className="workspace-panel record-list">
      {inbox.isPending && <SkeletonRows label="Loading notifications…" count={4} />}
      {inbox.isError && <QueryFailure error={inbox.error} retry={() => void inbox.refetch()} />}
      {inbox.isSuccess && items.length === 0 && <p className="record-empty">No notifications to show.</p>}
      {inbox.isSuccess && items.length > 0 && filtered.length === 0 && (
        <p className="record-empty">You’re all caught up — no unread notifications.</p>
      )}
      {grouped.map((group) => (
        <section key={group.label} className="timeline-group" aria-label={group.label}>
          <h3 className="timeline-date">{group.label}</h3>
          <ul className="divide-y divide-neutral-200">
            {group.items.map((entry) => <li key={entry.activity.id} className={`notification-item${entry.read ? '' : ' is-unread'}`}>
              <ActivityItem entry={entry.activity} timeZone={timeZone} />
              {!entry.read && <div className="notification-actions">
                <span className="status-tag">Unread</span>
                <button className={`${actionClass} quick-read-btn`} type="button" disabled={read.isPending}
                  aria-label={`Mark as read: ${descriptions[entry.activity.action] ?? entry.activity.action} · ${entry.activity.contextName} · ${entry.activity.actorName}`}
                  onClick={(event) => {
                    const link = event.currentTarget.closest('li')?.querySelector('a');
                    read.mutate(entry.activity.id, { onSuccess: () => link?.focus() });
                  }}>Mark as read</button>
              </div>}
            </li>)}
          </ul>
        </section>
      ))}
      {read.isPending && <p role="status">Updating unread status…</p>}
      {read.isError && <p role="alert">{read.error.message}</p>}
      <PageButtons pages={pages} next={inbox.data?.nextCursor} />
    </div>
  </section>;
}

export function PreferencesPage({ accountId }: { accountId: string }) {
  const settings = useQuery({
    queryKey: workspaceKey(accountId, 'notification-settings'),
    queryFn: async ({ signal }) => requireData(await getNotificationPreferences({ ...options, signal })),
    retry: false,
  });
  return <section className="workspace-page settings-page notification-settings" aria-labelledby="preferences-heading">
    <header className="settings-heading">
      <div className="settings-return-links">
        <Link className="ledger-back" to="/profile">Back to profile</Link>
        <Link className="ledger-back" to="/notifications">Inbox</Link>
      </div>
      <h2 id="preferences-heading" className="workspace-title">Notification preferences</h2>
    </header>
    {settings.isPending && <div className="workspace-panel"><Skeleton label="Loading preferences…" lines={4} /></div>}
    {settings.isError && <QueryFailure error={settings.error} retry={() => void settings.refetch()} />}
    {settings.data && <SettingsForm accountId={accountId} settings={settings.data} />}
  </section>;
}

function SettingsForm({ accountId, settings }: { accountId: string; settings: NotificationSettings }) {
  const [toast, setToast] = useState<string | null>(null);
  const changes = useWorkspaceAction(
    accountId,
    async (body: NotificationPreferences) =>
      requireData(await updateNotificationPreferences({ ...options, body, headers: await csrfHeaders() })),
    [['notification-settings']],
  );
  const push = useWorkspaceAction(
    accountId,
    async (enable: boolean) => {
      if (enable && settings.vapidPublicKey) {
        await enablePush(settings.vapidPublicKey);
      } else {
        requireNoContent(await unsubscribeFromPush({ ...options, headers: await csrfHeaders() }));
        const registration = await navigator.serviceWorker?.getRegistration();
        await (await registration?.pushManager.getSubscription())?.unsubscribe();
      }
    },
    [['notification-settings']],
  );
  const supported = 'serviceWorker' in navigator && 'PushManager' in window && 'Notification' in window;
  const labels = { expenses: 'Expense changes', payments: 'Payments and reversals', membership: 'Membership changes' } as const;
  const categories = ['expenses', 'payments', 'membership'] as const;
  const descriptions = {
    expenses: 'When someone adds or edits an expense.',
    payments: 'When a payment or reversal is reported or updated.',
    membership: 'When someone joins or leaves a group, or their role changes.',
  };
  return <div className="settings-form">
    {toast && <Toast message={toast} onDismiss={() => setToast(null)} />}
    <section className="workspace-panel settings-card">
      <fieldset disabled={changes.isPending} className="settings-form">
        <legend className="panel-title">New notifications</legend>
        <div className="settings-toggle-list">
          {categories.map((category) => <label key={category} className="settings-toggle-row">
            <span><strong id={`notification-${category}`}>{labels[category]}</strong>
              <small id={`notification-${category}-help`}>{descriptions[category]}</small></span>
            <input type="checkbox" className="settings-toggle" checked={settings.preferences[category]}
              aria-labelledby={`notification-${category}`} aria-describedby={`notification-${category}-help`}
              onChange={(event) => changes.mutate(
                { ...settings.preferences, [category]: event.target.checked },
                { onSuccess: () => setToast('Notification preferences updated.') },
              )} />
          </label>)}
        </div>
      </fieldset>
      {changes.isError && <p role="alert">{changes.error.message}</p>}
    </section>
    <section className="workspace-panel settings-card" aria-labelledby="push-settings-title">
      <div className="settings-push-heading">
        <h3 id="push-settings-title" className="panel-title">Push on this device</h3>
        <span className="status-tag" data-state={settings.deviceSubscribed ? 'CONFIRMED' : undefined}>
          {settings.deviceSubscribed ? 'On' : 'Off'}
        </span>
      </div>
      <p>Get alerts in this browser when SplitIt is closed.</p>
      {!settings.vapidPublicKey && !settings.deviceSubscribed && <p>Web Push is unavailable on this server.</p>}
      {(!supported && settings.vapidPublicKey) && <p>This browser does not support Web Push here.</p>}
      {(settings.deviceSubscribed || (supported && settings.vapidPublicKey)) && <button className={`${actionClass} mobile-wide-action`}
        type="button" disabled={push.isPending}
        onClick={() => push.mutate(!settings.deviceSubscribed, {
          onSuccess: () => setToast(!settings.deviceSubscribed ? 'Push notifications enabled.' : 'Push notifications disabled.'),
        })}>
        {settings.deviceSubscribed ? 'Disable push on this device' : 'Enable push on this device'}
      </button>}
      {push.isError && <p role="alert">{push.error.message}</p>}
    </section>
  </div>;
}

async function enablePush(key: string) {
  if (await Notification.requestPermission() !== 'granted') throw new Error('Browser notification permission was declined.');
  const encoded = key.replaceAll('-', '+').replaceAll('_', '/');
  const applicationServerKey = Uint8Array.from(atob(encoded), (character) => character.charCodeAt(0));
  const unavailable = new Promise<never>((_, reject) => AbortSignal.timeout(25_000).addEventListener('abort', () => {
    reject(new Error('The browser push service did not respond. Try again later.'));
  }, { once: true }));
  const registration = await Promise.race([navigator.serviceWorker.ready, unavailable]);
  const existing = await registration.pushManager.getSubscription();
  if (existing && existing.options.applicationServerKey
    && new Uint8Array(existing.options.applicationServerKey).some((byte, index) => byte !== applicationServerKey[index])) {
    await existing.unsubscribe();
  }
  const subscription = await Promise.race([
    registration.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey }),
    unavailable,
  ]);
  requireNoContent(await subscribeToPush({
    ...options, body: { endpoint: subscription.endpoint }, headers: await csrfHeaders(),
  }));
}

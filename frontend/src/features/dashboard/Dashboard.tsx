import { useQuery } from '@tanstack/react-query';
import { useRef, useState } from 'react';
import { Link } from 'react-router';
import { Skeleton, SkeletonRows } from '../../app/Skeleton';
import { WorkspaceIcon } from '../../app/WorkspaceIcon';
import { getDashboard } from '../../shared/api/generated/sdk.gen';
import type { DashboardContextKind } from '../../shared/api/generated/types.gen';
import { options, requireData } from '../../shared/api/session';
import { asDecimal } from '../expenses/expense-preview';
import { ReceiptReview } from '../finance/ReceiptReview';
import { QueryFailure, actionClass, fieldClass, workspaceKey } from '../collaboration/workspace';

function contextRoot(kind: DashboardContextKind, id: string) {
  return `/${kind === 'GROUP' ? 'groups' : 'friends'}/${id}`;
}

export function Dashboard({ accountId }: { accountId: string }) {
  const expensePicker = useRef<HTMLDialogElement>(null);
  const [ledgerSearch, setLedgerSearch] = useState('');
  const dashboard = useQuery({
    queryKey: workspaceKey(accountId, 'dashboard'),
    retry: false,
    queryFn: async ({ signal }) => requireData(await getDashboard({ ...options, signal })),
  });
  const data = dashboard.data;
  const inviteCount = data?.pendingInvitations ?? 0;
  const requestCount = data?.pendingFriendRequests ?? 0;
  const pending = data?.pendingPayments ?? [];
  const recent = data?.recentExpenses ?? [];
  const overview = data?.overview ?? [];
  const expenseTargets = data?.expenseTargets ?? [];
  const canSearchTargets = expenseTargets.length >= 6;
  const targetTerm = canSearchTargets ? ledgerSearch.trim().toLocaleLowerCase() : '';
  const matchingTargets = expenseTargets.filter((target) => target.name.toLocaleLowerCase().includes(targetTerm));

  return <section className="dashboard" aria-labelledby="dashboard-title">
    <header className="section-toolbar dashboard-heading">
      <h2 id="dashboard-title" className="workspace-title">Home</h2>
      <button className={`${actionClass} primary-action`} type="button" onClick={() => expensePicker.current?.showModal()}>
        <WorkspaceIcon name="plus" /> Add expense
      </button>
    </header>
    <div className="home-summary">
      <section className="workspace-panel surface-stack" aria-labelledby="home-overview">
        <h3 id="home-overview" className="panel-title">Financial overview</h3>
        {dashboard.isPending && <Skeleton label="Loading…" lines={3} />}
        {dashboard.isError && <QueryFailure error={dashboard.error} retry={() => void dashboard.refetch()} />}
        {dashboard.isSuccess && overview.length === 0 && <p className="dashboard-muted">No balances yet.</p>}
        {overview.map((row) => <div className="home-currency" key={row.currency}>
          <h4>{row.currency}</h4>
          <dl>
            <div><dt>You owe</dt><dd>{row.currency} {asDecimal(row.owedByYouMinor, row.minorUnits)}</dd></div>
            <div><dt>You’re owed</dt><dd>{row.currency} {asDecimal(row.owedToYouMinor, row.minorUnits)}</dd></div>
            <div><dt>Net balance</dt><dd>{row.currency} {asDecimal(row.netMinor, row.minorUnits)}</dd></div>
          </dl>
        </div>)}
      </section>
      <section className="workspace-panel surface-stack" aria-labelledby="home-attention">
        <h3 id="home-attention" className="panel-title">Needs attention</h3>
        {dashboard.isPending && <SkeletonRows label="Loading…" count={2} />}
        {dashboard.isError && <QueryFailure error={dashboard.error} retry={() => void dashboard.refetch()} />}
        {dashboard.isSuccess && !pending.length && !inviteCount && !requestCount && (
          <p className="dashboard-muted">You’re all caught up.</p>
        )}
        {inviteCount > 0 && <Link className="dashboard-link" to="/invitations">
          {inviteCount} group invitation{inviteCount === 1 ? '' : 's'} <WorkspaceIcon name="arrow" />
        </Link>}
        {requestCount > 0 && <Link className="dashboard-link" to="/friends#friend-requests-title">
          {requestCount} friend request{requestCount === 1 ? '' : 's'} <WorkspaceIcon name="arrow" />
        </Link>}
        {pending.map((payment) => {
          const root = contextRoot(payment.contextKind, payment.contextId);
          return payment.state === 'PENDING' && payment.canConfirm
            ? <ReceiptReview key={`${root}/${payment.paymentId}`}
              context={{ kind: payment.contextKind === 'GROUP' ? 'group' : 'direct', id: payment.contextId }}
              name={payment.contextName}
              payment={{
                id: payment.paymentId,
                payerName: payment.payerName,
                currency: payment.currency,
                amountMinor: payment.amountMinor,
                minorUnits: payment.minorUnits,
              }} />
            : <Link className="home-record dashboard-link" key={`${root}/${payment.paymentId}`}
              to={`${root}/balances?payment=${encodeURIComponent(payment.paymentId)}`} state={{ returnTo: '/' }}>
              <span><strong>{payment.payerName} → {payment.recipientName}</strong>
                <small>{payment.contextName} · {payment.needsReversalDecision
                  ? 'Reversal needs review' : 'Payment pending'}</small></span>
              <WorkspaceIcon name="next" />
            </Link>;
        })}
      </section>
      <section className="workspace-panel surface-stack" aria-labelledby="home-expenses">
        <h3 id="home-expenses" className="panel-title">Recent expenses</h3>
        {dashboard.isPending && <SkeletonRows label="Loading…" count={3} />}
        {dashboard.isError && <QueryFailure error={dashboard.error} retry={() => void dashboard.refetch()} />}
        {dashboard.isSuccess && recent.length === 0 && <p className="dashboard-muted">No expenses yet.</p>}
        {recent.length > 0 && <ul className="divide-y divide-neutral-200">
          {recent.map((expense) => {
            const root = contextRoot(expense.contextKind, expense.contextId);
            return <li key={`${root}/${expense.expenseId}`}>
              <Link className="home-record" to={`${root}/expenses/${expense.expenseId}`}>
                <span><strong>{expense.description}</strong><small>{expense.contextName} · <time dateTime={expense.date}>{expense.date}</time></small></span>
                <span className="record-amount">{expense.currency} {asDecimal(expense.amountMinor, expense.minorUnits)}</span>
              </Link>
            </li>;
          })}
        </ul>}
      </section>
    </div>
    <dialog ref={expensePicker} className="dashboard-picker" aria-labelledby="expense-picker-title">
      <div className="dashboard-picker-content">
        <header className="dashboard-section-heading">
          <h3 id="expense-picker-title" className="panel-title">Choose a ledger</h3>
          <button className="dashboard-close" type="button" aria-label="Close ledger picker" onClick={() => expensePicker.current?.close()}>
            <WorkspaceIcon name="close" />
          </button>
        </header>
        {expenseTargets.length === 0 && <p className="dashboard-muted">{dashboard.isPending
          ? 'Loading available ledgers…' : 'Create a group or open a friend’s expenses to get started.'}</p>}
        {dashboard.isError && <QueryFailure error={dashboard.error} retry={() => void dashboard.refetch()} />}
        {canSearchTargets && (
          <input type="search" className={fieldClass} aria-label="Search ledgers"
            placeholder="Search groups or friends" value={ledgerSearch}
            onChange={(event) => setLedgerSearch(event.target.value)} />
        )}
        {canSearchTargets && matchingTargets.length === 0 && (
          <p className="dashboard-muted" role="status">No ledgers match your search.</p>
        )}
        <ul className="dashboard-picker-list">
          {matchingTargets.map((target) => {
            const root = contextRoot(target.kind, target.id);
            return <li key={root}>
              <Link to={`${root}/expenses/new`} onClick={() => expensePicker.current?.close()}>
                <strong>{target.name}</strong><span>{target.currency}</span><WorkspaceIcon name="next" />
              </Link>
            </li>;
          })}
        </ul>
        <div className="dashboard-picker-footer">
          <Link className="dashboard-link" to="/groups" onClick={() => expensePicker.current?.close()}>Groups <WorkspaceIcon name="arrow" /></Link>
          <Link className="dashboard-link" to="/friends" onClick={() => expensePicker.current?.close()}>Friends <WorkspaceIcon name="arrow" /></Link>
        </div>
      </div>
    </dialog>
  </section>;
}

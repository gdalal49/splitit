import type { ReactNode } from 'react';
import { Link, NavLink } from 'react-router';
import { LedgerMark } from '../../app/LedgerMark';
import type { ExpenseContext } from '../expenses/expense-api';

export function LedgerNav({ context, balances = true }: { context: ExpenseContext; balances?: boolean }) {
  const group = context.kind === 'group';
  const base = group ? `/groups/${context.id}` : `/friends/${context.id}`;
  return <nav className="ledger-nav" aria-label="Ledger">
    <NavLink to={`${base}/expenses`}>Expenses</NavLink>
    {balances && <NavLink to={`${base}/balances`}>Balances</NavLink>}
    {group && <NavLink end to={base}>Group details</NavLink>}
  </nav>;
}

export function LedgerHeader({ id, name, meta, context, balances, back, action, summary }: {
  id?: string;
  name: string;
  meta?: ReactNode;
  context: ExpenseContext;
  balances?: boolean;
  back?: { to: string; label: string };
  action?: ReactNode;
  summary?: ReactNode;
}) {
  return <header className="ledger-header">
    {back && <Link className="ledger-back" to={back.to}><span aria-hidden="true">‹</span> {back.label}</Link>}
    <div className="ledger-heading">
      <LedgerMark name={name} groupId={context.kind === 'group' ? context.id : undefined} />
      <div className="ledger-heading-text">
        <h2 id={id} className="workspace-title">{name}</h2>
        {meta && <p>{meta}</p>}
      </div>
      {summary}
    </div>
    {action && <div className="ledger-heading-action">{action}</div>}
    <LedgerNav context={context} balances={balances} />
  </header>;
}

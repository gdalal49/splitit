import { useInfiniteQuery, useQuery } from '@tanstack/react-query';
import { useContext, useEffect, useState } from 'react';
import { Link, useLocation, useNavigate, useParams } from 'react-router';
import { listExpenseCategories, listExpenseCurrencies } from '../../shared/api/generated/sdk.gen';
import type { ExpenseCategory, ExpenseCurrency, ExpenseDetails, ExpenseLine } from '../../shared/api/generated/types.gen';
import { ApiError, options, requireData } from '../../shared/api/session';
import { actionClass, fieldClass, QueryFailure, workspaceKey } from '../collaboration/workspace';
import { LedgerHeader } from '../collaboration/LedgerNav';
import { Skeleton, SkeletonRows } from '../../app/Skeleton';
import { WorkspaceIcon } from '../../app/WorkspaceIcon';
import { TabRecoveryContext } from '../../app/tab-recovery';
import { ConversionDetails } from '../fx/ExchangeReview';
import { loadBalances, loadPayments } from '../finance/finance-api';
import { ReceiptReview } from '../finance/ReceiptReview';
import { ExpenseForm } from './ExpenseForm';
import type { ExpenseContext } from './expense-api';
import { loadExpense, loadExpenseContext, loadExpenses, writeExpense } from './expense-api';
import { asDecimal } from './expense-preview';

type Screen = 'list' | 'new' | 'detail' | 'edit';

export function ExpensesPage({ accountId, kind, screen }: { accountId: string; kind: ExpenseContext['kind']; screen: Screen }) {
  const params = useParams();
  const id = kind === 'group' ? params.groupId : params.friendId;
  if (!id) return <p role="alert">This expense context is unavailable.</p>;
  return <ExpenseWorkspace key={`${kind}:${id}:${screen}:${params.expenseId}`} accountId={accountId}
    context={{ kind, id }} screen={screen} expenseId={params.expenseId} />;
}

function ExpenseWorkspace({ accountId, context, screen, expenseId }: {
  accountId: string; context: ExpenseContext; screen: Screen; expenseId?: string;
}) {
  const base = context.kind === 'group' ? `/groups/${context.id}/expenses` : `/friends/${context.id}/expenses`;
  const recoveryRoute = screen === 'new' ? `${base}/new` : screen === 'edit' ? `${base}/${expenseId}/edit` : undefined;
  const recovery = useContext(TabRecoveryContext);
  const scope = useQuery({
    queryKey: workspaceKey(accountId, 'expense-context', context.kind, context.id),
    queryFn: ({ signal }) => loadExpenseContext(context, signal),
    retry: false,
  });
  const balances = useQuery({
    queryKey: workspaceKey(accountId, 'balances', context.kind, context.id),
    queryFn: ({ signal }) => loadBalances(context, signal),
    enabled: (screen === 'list' || screen === 'new') && !!scope.data?.baseCurrency, retry: false,
  });
  const categories = useQuery({
    queryKey: workspaceKey(accountId, 'expense-categories'),
    queryFn: async ({ signal }) => requireData(await listExpenseCategories({ ...options, signal })),
    retry: false, staleTime: 300_000,
  });
  const currencies = useQuery({
    queryKey: workspaceKey(accountId, 'currency-scales'),
    queryFn: async ({ signal }) => requireData(await listExpenseCurrencies({ ...options, signal })),
    retry: false, staleTime: 300_000,
  });

  useEffect(() => {
    if (!recoveryRoute) return;
    const inaccessible = scope.error instanceof ApiError && [403, 404].includes(scope.error.status);
    if (inaccessible || (screen === 'new' && scope.data?.canWrite === false)) recovery?.clearExpense(accountId, recoveryRoute);
  }, [accountId, recovery, recoveryRoute, scope.data, scope.error, screen]);

  if (scope.isError) return <QueryFailure error={scope.error} retry={() => void scope.refetch()} />;
  if (scope.isPending) return <section className="workspace-page"><div className="workspace-panel"><SkeletonRows label="Loading ledger…" count={4} /></div></section>;

  const resources = { accountId, context, base, ...scope.data, categories: categories.data ?? [], currencies: currencies.data ?? [] };
  const viewer = balances.data?.net.find((person) => person.participantId === balances.data?.viewerId);
  const editing = screen === 'new' || screen === 'edit';
  const overview = screen === 'list';
  const hasLedgerCurrency = !!scope.data.baseCurrency;
  const balanceLabel = !viewer || viewer.amountMinor === '0' ? 'No net balance'
    : viewer.amountMinor.startsWith('-') ? 'You owe' : 'You’re owed';
  const formReady = currencies.isSuccess && categories.isSuccess;
  return (
    <section className="workspace-page" aria-labelledby="expense-page-title">
      <LedgerHeader id="expense-page-title" name={scope.data.title} context={context}
        meta={context.kind === 'group' ? [scope.data.baseCurrency, `${scope.data.people.filter((person) => person.active).length} members`].join(' · ') : scope.data.baseCurrency}
        back={screen === 'list' ? (context.kind === 'group' ? { to: '/groups', label: 'Back to groups' }
          : { to: '/friends', label: 'Back to friends' }) : { to: base, label: 'Back to expenses' }}
        balances={context.kind === 'group' || scope.data.baseCurrency !== null}
        action={screen === 'list' && <div className="ledger-actions">
          {scope.data.baseCurrency && (
            <a className={actionClass}
              href={context.kind === 'group'
                ? `/api/v1/groups/${context.id}/expenses/export.csv`
                : `/api/v1/direct-contexts/${context.id}/expenses/export.csv`}
              download>Export CSV</a>
          )}
          {scope.data.canWrite && (
            <Link to={`${base}/new`} className={`${actionClass} primary-action ledger-wide-action`}><WorkspaceIcon name="plus" />Add expense</Link>
          )}
        </div>} />
      {overview && <section className="group-overview-balance" aria-labelledby="group-net-heading">
        <div className="group-overview-amount" data-direction={viewer?.amountMinor.startsWith('-') ? 'owe'
          : viewer && viewer.amountMinor !== '0' ? 'owed' : undefined}>
          <h3 id="group-net-heading">Your balance</h3>
          {!hasLedgerCurrency && <p>No shared balance yet.</p>}
          {hasLedgerCurrency && balances.isPending && <Skeleton label="Loading balance…" lines={2} />}
          {balances.isError && <QueryFailure error={balances.error} retry={() => void balances.refetch()} />}
          {balances.isSuccess && <>
            <small>{balanceLabel}</small>
            <strong>{money(viewer?.amountMinor.replace(/^-/, '') ?? '0', balances.data.currency, resources.currencies)}</strong>
          </>}
        </div>
        {hasLedgerCurrency && <Link className={actionClass} to={base.replace(/expenses$/, 'balances')}>
          {scope.data.canWrite && (context.kind === 'direct' || (viewer && viewer.amountMinor !== '0')) ? 'Settle up' : 'View balances'}
          <WorkspaceIcon name="next" />
        </Link>}
      </section>}
      {editing && <h3 className="section-title">{screen === 'edit' ? 'Edit expense' : 'Record expense'}</h3>}
      {currencies.isError && <QueryFailure error={currencies.error} retry={() => void currencies.refetch()} />}
      {editing && categories.isError && <QueryFailure error={categories.error} retry={() => void categories.refetch()} />}
      {editing && !formReady && (currencies.isPending || categories.isPending) && <div className="workspace-panel"><Skeleton label="Loading expense form…" lines={5} /></div>}
      {screen === 'list' && <ExpenseList {...resources} />}
      {screen === 'new' && (scope.data.canWrite ? formReady && <Editor {...resources} viewerId={balances.data?.viewerId} recoveryRoute={recoveryRoute} /> : <p>This context is read-only.</p>)}
      {(screen === 'detail' || screen === 'edit') && expenseId && (
        <SavedExpense {...resources} expenseId={expenseId} editing={screen === 'edit'} formReady={formReady} recoveryRoute={recoveryRoute} />
      )}
    </section>
  );
}

type Resources = {
  accountId: string;
  context: ExpenseContext;
  base: string;
} & Awaited<ReturnType<typeof loadExpenseContext>> & {
  categories: ExpenseCategory[];
  currencies: ExpenseCurrency[];
};

function money(minor: string, code: string, currencies: Resources['currencies']) {
  const digits = currencies.find((item) => item.code === code)?.minorUnits;
  return digits === undefined ? `${code} · Amount unavailable` : `${code} ${asDecimal(minor, digits)}`;
}

function ExpenseList({ accountId, context, base, canWrite, currencies, title, baseCurrency, categories }: Resources) {
  const location = useLocation();
  const navigate = useNavigate();
  const [showHistory, setShowHistory] = useState(false);
  const [showSettlements, setShowSettlements] = useState(false);
  const [search, setSearch] = useState('');
  const [categoryFilter, setCategoryFilter] = useState('ALL');
  const isDirect = context.kind === 'direct';
  const recentTitle = isDirect ? 'Recent shared expenses' : 'Recent expenses';
  const pendingTitle = isDirect ? 'Pending payments' : 'Pending settlements';
  const [saved] = useState(() => location.state?.expenseSaved === true);
  useEffect(() => {
    if (location.state?.expenseSaved) void navigate(base, { replace: true, preventScrollReset: true });
  }, [base, location.state, navigate]);
  const payments = useQuery({
    queryKey: workspaceKey(accountId, 'payments', context.kind, context.id),
    queryFn: ({ signal }) => loadPayments(context, signal),
    enabled: !!baseCurrency, retry: false,
  });
  const pending = payments.data?.filter((payment) =>
    payment.state === 'PENDING' || payment.reversals.some((reversal) => reversal.state === 'PENDING')) ?? [];
  const settlementRows = [...pending].sort((first, second) =>
    Number(second.canConfirm || second.reversals.some((reversal) => reversal.canDecide))
      - Number(first.canConfirm || first.reversals.some((reversal) => reversal.canDecide)));
  const expenses = useInfiniteQuery({
    queryKey: workspaceKey(accountId, 'expenses', context.kind, context.id),
    queryFn: ({ pageParam, signal }) => loadExpenses(context, pageParam, signal),
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
    retry: false,
  });
  const rows = expenses.data?.pages.flatMap((page) => page.expenses) ?? [];
  const term = showHistory ? search.trim().toLocaleLowerCase() : '';
  const visibleRows = (showHistory ? rows : rows.slice(0, 5)).filter((expense) => {
    if (!showHistory) return true;
    if (categoryFilter !== 'ALL' && expense.categoryCode !== categoryFilter) return false;
    if (!term) return true;
    const catLabel = (categories.find((item) => item.code === expense.categoryCode)?.label ?? expense.categoryCode).toLocaleLowerCase();
    return expense.description.toLocaleLowerCase().includes(term) || catLabel.includes(term);
  });
  const usedCategories = showHistory
    ? [...new Set(rows.map((expense) => expense.categoryCode))]
    : [];
  return (
    <>
    {saved && <p className="success-note" role="status"><WorkspaceIcon name="check" /> Expense added to {title}</p>}
    <div className="group-overview-sections">
    <section className="workspace-panel record-list" aria-labelledby="group-settlements-title">
      <h3 id="group-settlements-title" className="panel-title">{pendingTitle}</h3>
      {baseCurrency && payments.isPending && <SkeletonRows label="Loading payments…" count={2} />}
      {payments.isError && <QueryFailure error={payments.error} retry={() => void payments.refetch()} />}
      {(!baseCurrency || (payments.isSuccess && pending.length === 0)) &&
        <p className="record-empty">{isDirect ? 'No pending payments.' : 'No pending settlements.'}</p>}
      {pending.length > 0 && <ul className="divide-y divide-neutral-200">
        {(showSettlements ? settlementRows : settlementRows.slice(0, 3)).map((payment) => <li key={payment.id} className="group-settlement-row">
          {payment.state === 'PENDING' && payment.canConfirm
            ? <ReceiptReview context={context} payment={payment} currencies={currencies} />
            : <Link className="home-record" state={{ returnTo: base }}
              to={`${base.replace(/expenses$/, 'balances')}?payment=${encodeURIComponent(payment.id)}`}>
              <span><strong>{payment.payerName} → {payment.recipientName}</strong>
                <small>{payment.state === 'PENDING' ? 'Awaiting confirmation' : 'Reversal awaiting decision'}</small></span>
              <span className="record-amount">{money(payment.amountMinor, payment.currency, currencies)}</span>
              <WorkspaceIcon name="next" />
            </Link>}
        </li>)}
      </ul>}
      {pending.length > 3 && <button className={actionClass} type="button" aria-expanded={showSettlements}
        onClick={() => setShowSettlements(!showSettlements)}>
        {showSettlements ? 'Show fewer settlements' : `View all ${pending.length} pending settlements`}
      </button>}
    </section>
    <section className="workspace-panel record-list" aria-labelledby="expense-history-title">
      <h3 id="expense-history-title" className="panel-title">{showHistory ? 'Expense history' : recentTitle}</h3>
      {!canWrite && <p className="status-note">This context is read-only.</p>}
      {expenses.isPending && <SkeletonRows label="Loading expense history…" count={4} />}
      {expenses.isError && <QueryFailure error={expenses.error} retry={() => void expenses.refetch()} />}
      {showHistory && rows.length > 0 && (
        <div className="space-y-2">
          <input type="search" className={fieldClass} aria-label="Search expenses"
            placeholder="Search by description or category" value={search}
            onChange={(event) => setSearch(event.target.value)} />
          {usedCategories.length > 1 && (
            <div className="filter-chips" role="group" aria-label="Filter expenses by category">
              <button type="button" className="filter-chip" aria-pressed={categoryFilter === 'ALL'}
                onClick={() => setCategoryFilter('ALL')}>All</button>
              {usedCategories.map((code) => (
                <button key={code} type="button" className="filter-chip" aria-pressed={categoryFilter === code}
                  onClick={() => setCategoryFilter(code)}>
                  {categories.find((item) => item.code === code)?.label ?? code}
                </button>
              ))}
            </div>
          )}
        </div>
      )}
      {expenses.isSuccess && rows.length === 0 && <p className="record-empty">No expenses yet.</p>}
      {expenses.isSuccess && showHistory && rows.length > 0 && visibleRows.length === 0 && (
        <p className="record-empty">No expenses match your filter.</p>
      )}
      <ul className="divide-y divide-neutral-200">
        {visibleRows.map((expense) => <li key={expense.id}>
          <Link className="expense-record-row" to={`${base}/${expense.id}`}>
            <span className="record-icon"><WorkspaceIcon name="receipt" /></span>
            <span className="dashboard-ledger-name">
              <strong>{expense.description}</strong>
              <small>{categories.find((item) => item.code === expense.categoryCode)?.label ?? expense.categoryCode} · <time dateTime={expense.date}>{expense.date}</time></small>
            </span>
            <span className="record-amount">{money(expense.amountMinor, expense.currency, currencies)}
              {expense.currency !== expense.baseCurrency && <small>{money(expense.baseAmountMinor, expense.baseCurrency, currencies)}</small>}</span>
            <WorkspaceIcon name="next" />
          </Link>
        </li>)}
      </ul>
      {(showHistory || rows.length > 5 || expenses.hasNextPage) && <button className={actionClass} type="button"
        onClick={() => setShowHistory(!showHistory)}>{showHistory ? 'Show recent expenses' : 'View all expenses'}</button>}
      {showHistory && expenses.hasNextPage && <button className={actionClass} type="button" disabled={expenses.isFetchingNextPage}
        onClick={() => void expenses.fetchNextPage()}>Load more expenses</button>}
    </section>
    </div>
    </>
  );
}

function SavedExpense({ expenseId, editing, formReady, recoveryRoute, ...resources }: Resources & {
  expenseId: string; editing: boolean; formReady: boolean; recoveryRoute?: string;
}) {
  const [formRevision, resetForm] = useState(0);
  const recovery = useContext(TabRecoveryContext);
  const result = useQuery({
    queryKey: workspaceKey(resources.accountId, 'expense', resources.context.kind, resources.context.id, expenseId),
    queryFn: ({ signal }) => loadExpense(resources.context, expenseId, signal),
    retry: false,
  });
  useEffect(() => {
    if (!recoveryRoute) return;
    const inaccessible = result.error instanceof ApiError && [403, 404].includes(result.error.status);
    if (inaccessible || result.data?.expense.canEdit === false) recovery?.clearExpense(resources.accountId, recoveryRoute);
  }, [recovery, recoveryRoute, resources.accountId, result.data, result.error]);
  if (result.isPending) return <div className="workspace-panel"><Skeleton label="Loading expense…" lines={5} /></div>;
  if (result.isError) return <QueryFailure error={result.error} retry={() => void result.refetch()} />;

  const { expense } = result.data;
  if (editing) {
    if (!expense.canEdit) return <p role="alert">{resources.canWrite ? "You do not have permission to edit this expense." : "This ledger is read-only. You can still view the saved expense."}</p>;
    if (!formReady) return null;
    return <Editor key={formRevision} {...resources} initial={result.data} recoveryRoute={recoveryRoute} onReload={() => {
      void result.refetch().then((refreshed) => { if (refreshed.isSuccess) resetForm((current) => current + 1); });
    }} />;
  }

  const category = resources.categories.find((item) => item.code === expense.categoryCode)?.label ?? expense.categoryCode;
  const strategy = { EQUAL: 'Equal', EXACT: 'Exact amounts', PERCENTAGE: 'Percentages' }[result.data.strategy];
  return (
    <article className="surface-stack">
      <header className="record-banner">
        <div>
          <h3 className="section-title">{expense.description}</h3>
          <p><time dateTime={expense.date}>{expense.date}</time> · {category}</p>
        </div>
        <p className="statement-amount">{money(expense.amountMinor, expense.currency, resources.currencies)}</p>
      </header>
      {result.data.conversion && <p className="status-note">{money(expense.baseAmountMinor, expense.baseCurrency, resources.currencies)} · <ConversionDetails quote={result.data.conversion} /></p>}
      {expense.financiallyLocked && <p className="status-note">Financial details are locked. Authorized editors can still update the description, category and notes.</p>}
      <div className="workspace-columns record-splits">
        <ExpenseLines title="Paid by" rows={result.data.payers} resources={resources} currency={expense.currency} baseCurrency={expense.baseCurrency} />
        <ExpenseLines title={`Split · ${strategy}`} rows={result.data.participants} resources={resources} currency={expense.currency} baseCurrency={expense.baseCurrency} />
      </div>
      {result.data.notes && <section className="workspace-panel surface-stack"><h4 className="panel-title">Notes</h4><p className="whitespace-pre-wrap">{result.data.notes}</p></section>}
      {expense.canEdit && <Link className={`${actionClass} primary-action mobile-wide-action`} to={`${resources.base}/${expenseId}/edit`}>Edit expense</Link>}
    </article>
  );
}

function ExpenseLines({ title, rows, resources, currency, baseCurrency }: {
  title: string; rows: ExpenseLine[]; resources: Resources; currency: string; baseCurrency: string;
}) {
  return <section className="workspace-panel record-list">
    <h4 className="panel-title">{title}</h4>
    <ul className="divide-y divide-neutral-200">
      {rows.map((row) => <li key={row.participantId} className="workspace-row">
        <span>{resources.people.find((person) => person.id === row.participantId)?.displayName ?? 'Participant unavailable'}
          {row.percentage !== null && ` (${row.percentage}%)`}</span>
        <span className="record-amount">{money(row.amountMinor, currency, resources.currencies)}{currency !== baseCurrency &&
          <small>{money(row.baseAmountMinor, baseCurrency, resources.currencies)}</small>}</span>
      </li>)}
    </ul>
  </section>;
}

function Editor({ initial, onReload, recoveryRoute, viewerId, ...resources }: Resources & {
  initial?: ExpenseDetails; onReload?: () => void; recoveryRoute?: string; viewerId?: string;
}) {
  const navigate = useNavigate();
  const people = initial?.expense.financiallyLocked ? resources.people : resources.people.filter((person) => person.active);
  return <ExpenseForm {...resources} groupId={resources.context.kind === 'group' ? resources.context.id : undefined}
    friendId={resources.context.kind === 'direct' && resources.baseCurrency ? resources.context.id : undefined} people={people} initial={initial} recoveryRoute={recoveryRoute} onReload={onReload ?? (() => undefined)}
    submitExpense={(draft, key, currency, expectedVersion) => writeExpense(resources.context, draft, key, currency,
      initial && expectedVersion !== undefined ? { expenseId: initial.expense.id, expectedVersion } : undefined)}
    viewerId={viewerId} onSaved={(result) => {
      if (initial) void navigate(`${resources.base}/${result.expense.id}`, { replace: true });
      else void navigate(resources.base, { replace: true, state: { expenseSaved: true } });
    }} />;
}

import { useQuery } from '@tanstack/react-query';
import { useContext, useEffect, useId, useMemo, useRef, useState } from 'react';
import type { FormEvent, MouseEvent } from 'react';
import { Link, useLocation, useParams, useSearchParams } from 'react-router';
import { listExpenseCurrencies } from '../../shared/api/generated/sdk.gen';
import type { BalanceTransfer, BalanceView, ExpenseCurrency, SettlementReport, SettlementView } from '../../shared/api/generated/types.gen';
import { ApiError, options, requireData } from '../../shared/api/session';
import { TabRecoveryContext } from '../../app/tab-recovery';
import { Skeleton, SkeletonRows } from '../../app/Skeleton';
import { dateToday, dateYesterday } from '../../shared/dates';
import { actionClass, fieldClass, QueryFailure, useWorkspaceAction, workspaceKey } from '../collaboration/workspace';
import { LedgerHeader } from '../collaboration/LedgerNav';
import { ReceiptReview } from './ReceiptReview';
import { WorkspaceIcon } from '../../app/WorkspaceIcon';
import { LedgerMark } from '../../app/LedgerMark';
import { asDecimal, minorUnits } from '../expenses/expense-preview';
import { loadExpenseContext } from '../expenses/expense-api';
import { ConversionDetails, ExchangeReview, useExchangeReview } from '../fx/ExchangeReview';
import { actOnPayment, loadBalances, loadPayments, recordPayment } from './finance-api';
import type { Context, PaymentAction } from './finance-api';

type Choice = BalanceTransfer & { kind: SettlementReport['kind']; payer: string; recipient: string };
type PaymentFilter = 'ALL' | 'PENDING' | 'CONFIRMED' | 'REJECTED' | 'REVERSED';

const PAYMENT_METHODS = ['UPI', 'Bank transfer', 'Cash', 'Card'] as const;

export function FinancePage({ accountId, kind }: { accountId: string; kind: Context['kind'] }) {
  const params = useParams();
  const id = kind === 'group' ? params.groupId : params.friendId;
  return id ? <FinanceWorkspace key={`${kind}:${id}`} accountId={accountId} context={{ kind, id }} />
    : <p role="alert">This balance context is unavailable.</p>;
}

function FinanceWorkspace({ accountId, context }: { accountId: string; context: Context }) {
  const recovery = useContext(TabRecoveryContext);
  const [search] = useSearchParams();
  const { pathname, state: routeState } = useLocation();
  const origin = routeState?.returnTo;
  const ledgerExpenses = pathname.replace(/balances$/, 'expenses');
  const returnTo = origin === '/' || origin === ledgerExpenses ? origin : pathname;
  const selectedPayment = search.get('payment');
  const [choice, select] = useState<Choice | null>(null);
  const [paymentFilter, setPaymentFilter] = useState<PaymentFilter>('ALL');
  const trigger = useRef<HTMLButtonElement>(null);
  const history = useRef<HTMLHeadingElement>(null);

  function openPayment(next: Choice, button: HTMLButtonElement) {
    trigger.current = button;
    select(next);
  }

  function closePayment() {
    select(null);
    requestAnimationFrame(() => {
      if (trigger.current?.isConnected) trigger.current.focus();
      else history.current?.focus();
    });
  }
  const balanceQuery = useQuery({
    queryKey: workspaceKey(accountId, 'balances', context.kind, context.id),
    queryFn: ({ signal }) => loadBalances(context, signal), enabled: !selectedPayment, retry: false,
  });
  const payments = useQuery({
    queryKey: workspaceKey(accountId, 'payments', context.kind, context.id),
    queryFn: ({ signal }) => loadPayments(context, signal), retry: false,
  });
  const scope = useQuery({
    queryKey: workspaceKey(accountId, 'expense-context', context.kind, context.id),
    queryFn: ({ signal }) => loadExpenseContext(context, signal), retry: false,
  });
  const scales = useQuery({
    queryKey: workspaceKey(accountId, 'currency-scales'), retry: false, staleTime: 300_000,
    queryFn: async ({ signal }) => requireData(await listExpenseCurrencies({ ...options, signal })),
  });
  const allPayments = useMemo(() => payments.data ?? [], [payments.data]);
  const counts = useMemo(() => {
    const map = { ALL: allPayments.length, PENDING: 0, CONFIRMED: 0, REJECTED: 0, REVERSED: 0 };
    for (const record of allPayments) {
      if (record.reversals.some((r) => r.state === 'APPROVED')) map.REVERSED += 1;
      else if (record.state === 'PENDING') map.PENDING += 1;
      else if (record.state === 'CONFIRMED') map.CONFIRMED += 1;
      else if (record.state === 'REJECTED') map.REJECTED += 1;
    }
    return map;
  }, [allPayments]);
  const filteredPayments = useMemo(() => allPayments.filter((record) => {
    if (paymentFilter === 'ALL') return true;
    const isReversed = record.reversals.some((r) => r.state === 'APPROVED');
    if (paymentFilter === 'REVERSED') return isReversed;
    if (isReversed) return false;
    return record.state === paymentFilter;
  }), [allPayments, paymentFilter]);

  if (scales.isError) return <QueryFailure error={scales.error} retry={() => void scales.refetch()} />;
  if (scales.isPending) return <section className="workspace-page"><div className="workspace-panel"><Skeleton label="Loading currencies…" lines={3} /></div></section>;
  const currencies = scales.data;
  const payment = allPayments.find((entry) => entry.id === selectedPayment);
  const balances = balanceQuery.data;
  const digits = currencies.find((currency) => currency.code === balances?.currency)?.minorUnits;
  const money = (value: string) => `${balances?.currency} ${signedDecimal(value, digits ?? 0)}`;
  const ledgerTitle = scope.data?.title;
  const activeChoice = choice && balances?.writable && ledgerTitle && digits !== undefined ? choice : null;
  const interrupted = recovery?.getPaymentAttempt(accountId, `${context.kind}:${context.id}`);

  const maxAbsNet = balances ? balances.net.reduce((max, row) => {
    const val = BigInt(row.amountMinor);
    const abs = val < 0n ? -val : val;
    return abs > max ? abs : max;
  }, 0n) : 0n;

  function paymentRecord(record: SettlementView, detail = false) {
    const baseDigits = currencies.find((currency) => currency.code === record.baseCurrency)?.minorUnits;
    const formatBase = (value: string) => baseDigits === undefined ? 'Currency precision unavailable'
      : `${record.baseCurrency} ${signedDecimal(value, baseDigits)}`;
    return <Payment key={record.id} payment={record} context={context} money={formatBase}
      currencies={currencies} accountId={accountId} detail={detail} ledgerTitle={ledgerTitle} />;
  }

  if (selectedPayment) return (
    <section className="workspace-page" aria-label="Payment detail">
      <LedgerHeader context={context} name={ledgerTitle ?? 'Payment detail'} meta={ledgerTitle && 'Payment detail'}
        back={{ to: returnTo, label: returnTo === '/' ? 'Back to Home' : returnTo === ledgerExpenses ? 'Back to expenses' : 'Back to balances and settlements' }} />
      {scope.isError && <QueryFailure error={scope.error} retry={() => void scope.refetch()} />}
      {payments.isPending && <div className="workspace-panel"><Skeleton label="Loading payment…" lines={4} /></div>}
      {payments.isError && <QueryFailure error={payments.error} retry={() => void payments.refetch()} />}
      {payments.isSuccess && (payment ? paymentRecord(payment, true) : <p role="alert">This payment is unavailable.</p>)}
    </section>
  );

  const filterOptions: Array<{ key: PaymentFilter; label: string }> = [
    { key: 'ALL', label: 'All' },
    { key: 'PENDING', label: 'Pending' },
    { key: 'CONFIRMED', label: 'Confirmed' },
    { key: 'REJECTED', label: 'Rejected' },
    { key: 'REVERSED', label: 'Reversed' },
  ].filter((option) => option.key === 'ALL' || counts[option.key as PaymentFilter] > 0) as Array<{ key: PaymentFilter; label: string }>;

  return (
    <section className={`workspace-page${context.kind === 'group' ? ' finance-group' : ''}`} aria-label="Balances and settlements">
      <div className="finance-overview surface-stack">
        <LedgerHeader context={context} name={ledgerTitle ?? 'Balances and settlements'}
          meta={ledgerTitle && `Balances and settlements${balances ? ` · ${balances.currency}` : ''}`}
          action={<a className="dashboard-link" href="#payments-title">Payment history</a>} />
        {scope.isError && <QueryFailure error={scope.error} retry={() => void scope.refetch()} />}
        {ledgerTitle && allPayments.filter((record) => record.state === 'PENDING' && record.canConfirm).map((record) =>
          <ReceiptReview key={record.id} context={context} name={ledgerTitle} payment={record} currencies={currencies} />)}
        {balances && !balances.writable && <p className="status-note">This ledger is read-only. You can still view recorded payments and balances.</p>}
        {interrupted && !activeChoice && <p role="status" className="status-note">A payment save may have gone through. Check Payment history before retrying.</p>}
      </div>
      <div className="workspace-columns finance-columns">
        <div className="finance-overview balance-surface surface-stack">
          {balanceQuery.isError && <QueryFailure error={balanceQuery.error} retry={() => void balanceQuery.refetch()} />}
          {balanceQuery.isPending && <div className="workspace-panel"><SkeletonRows label="Loading balances…" count={3} /></div>}
          {balances && (digits === undefined ? <p role="alert">Currency precision is unavailable.</p> : <>
          <section aria-labelledby="net-title" className="workspace-panel record-list">
            <h3 id="net-title" className="panel-title">Net balances</h3>
            <ul className="balance-bar-list">{balances.net.map((row) => {
              const raw = BigInt(row.amountMinor);
              const abs = raw < 0n ? -raw : raw;
              const pct = maxAbsNet > 0n ? Number((abs * 1000n) / maxAbsNet) / 10 : 0;
              const direction = raw > 0n ? 'owed' : raw < 0n ? 'owe' : undefined;
              return (
                <li key={row.participantId} className="balance-bar-row">
                  <div className="balance-bar-top">
                    <span className="person-label"><LedgerMark name={row.name} />{row.name}{!row.active && ' · Departed'}</span>
                    <strong className={`record-amount${direction === 'owed' ? ' balance-amount-owed' : direction === 'owe' ? ' balance-amount-owe' : ''}`}>
                      {money(row.amountMinor)}
                    </strong>
                  </div>
                  <div className="balance-bar-track" aria-hidden="true">
                    <span className="balance-bar-fill" data-direction={direction} style={{ width: `${direction ? Math.max(6, Math.min(100, pct)) : 0}%` }} />
                  </div>
                </li>
              );
            })}</ul>
          </section>
          <div className="workspace-panel record-list">
            <DebtList rows={balances.original} balances={balances} choice={choice}
              choose={openPayment} money={money} ready={!!ledgerTitle} />
          </div>
          </>)}
        </div>
        <section aria-labelledby="payments-title" className="finance-history workspace-panel space-y-3">
          <div className="section-toolbar">
            <h3 id="payments-title" ref={history} tabIndex={-1} className="panel-title">Payment history</h3>
            {allPayments.length > 0 && filterOptions.length > 1 && (
              <div className="filter-chips" role="group" aria-label="Filter payments">
                {filterOptions.map((option) => (
                  <button key={option.key} type="button" className="filter-chip"
                    aria-pressed={paymentFilter === option.key}
                    onClick={() => setPaymentFilter(option.key)}>
                    {option.label}
                    <span className="filter-chip-count">{counts[option.key]}</span>
                  </button>
                ))}
              </div>
            )}
          </div>
          {payments.isPending && <SkeletonRows label="Loading payments…" count={2} />}
          {payments.isError && <QueryFailure error={payments.error} retry={() => void payments.refetch()} />}
          {payments.isSuccess && allPayments.length === 0 && <p className="record-empty">No payments recorded.</p>}
          {payments.isSuccess && allPayments.length > 0 && filteredPayments.length === 0 && (
            <p className="record-empty">No payments match this filter.</p>
          )}
          {filteredPayments.map((record) => paymentRecord(record))}
        </section>
      </div>
      {activeChoice && balances && ledgerTitle && digits !== undefined && (
        <PaymentDialog key={`${activeChoice.payerId}:${activeChoice.recipientId}:${activeChoice.kind}`}
          accountId={accountId} context={context} ledgerTitle={ledgerTitle} choice={activeChoice}
          currency={balances.currency} digits={digits} currencies={currencies} close={closePayment} />
      )}
    </section>
  );
}

function DebtList({ rows, balances, choice, choose, money, ready }: {
  rows: BalanceTransfer[]; balances: BalanceView; choice: Choice | null;
  choose: (choice: Choice, trigger: HTMLButtonElement) => void; money: (amount: string) => string; ready: boolean;
}) {
  const label = useId();
  const people = new Map(balances.net.map((person) => [person.participantId, person]));
  return <section aria-labelledby={label} className="record-list">
    <h3 id={label} className="panel-title">Original debts</h3>
    {rows.length === 0 && <p className="record-empty">All settled — no original debts.</p>}
    <ul>{rows.map((row) => {
      const payer = people.get(row.payerId);
      const recipient = people.get(row.recipientId);
      const writable = balances.writable && payer?.active && recipient?.active;
      const active = choice?.payerId === row.payerId && choice.recipientId === row.recipientId;
      return <li key={`${row.payerId}:${row.recipientId}`} className="debt-row-card">
        <div className="debt-row-head">
          <span className="debt-row-parties">
            <LedgerMark name={payer?.name ?? ''} />
            <span>{payer?.name} owes {recipient?.name}</span>
          </span>
          <strong className="record-amount">{money(row.amountMinor)}</strong>
        </div>
        {writable && <div className="workspace-action-row debt-row-actions">
          {balances.viewerId === row.payerId && <button className={`${actionClass} primary-action`} type="button" disabled={!ready} aria-pressed={active && choice.kind === 'REPORT'}
            aria-label={`Report payment to ${recipient.name}`}
            onClick={(event) => choose({ ...row, kind: 'REPORT', payer: payer.name, recipient: recipient.name }, event.currentTarget)}>Report payment</button>}
          {balances.viewerId === row.recipientId && <button className={`${actionClass} primary-action`} type="button" disabled={!ready}
            aria-label={`Record receipt from ${payer.name}`}
            onClick={(event) => choose({ ...row, kind: 'RECEIPT', payer: payer.name, recipient: recipient.name }, event.currentTarget)}>Record receipt</button>}
          {balances.admin && recipient.guest && <button className={actionClass} type="button" disabled={!ready}
            aria-label={`Acknowledge payment for ${recipient.name} from ${payer.name}`}
            onClick={(event) => choose({ ...row, kind: 'ADMIN_RECEIPT', payer: payer.name, recipient: recipient.name }, event.currentTarget)}>Acknowledge for guest</button>}
        </div>}
      </li>;
    })}</ul>
  </section>;
}

function PaymentDialog({ accountId, context, ledgerTitle, choice, currency, digits, currencies, close }: {
  accountId: string; context: Context; ledgerTitle: string; choice: Choice; currency: string; digits: number; currencies: ExpenseCurrency[]; close: () => void;
}) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const label = useId();
  const recovery = useContext(TabRecoveryContext);
  const route = `${context.kind}:${context.id}`;
  const attempt = useRef<{ signature: string; key: string } | null>(null);
  const save = useWorkspaceAction(
    accountId,
    ({ body, key }: { body: SettlementReport; key: string }) => recordPayment(context, body, key),
    [['balances', context.kind, context.id], ['payments', context.kind, context.id], ['groups'], ['dashboard'], ['activity'], ['notifications']],
  );
  const [error, setError] = useState('');
  const amountInput = useRef<HTMLInputElement>(null);
  const formTitle = useRef<HTMLHeadingElement>(null);
  const formError = useRef<HTMLParagraphElement>(null);

  const todayStr = dateToday();
  const yesterdayStr = dateYesterday();
  const [originalCurrency, setOriginalCurrency] = useState(currency);
  const [date, setDate] = useState(todayStr);
  const [showDatePicker, setShowDatePicker] = useState(false);
  const [entered, setEntered] = useState(() => asDecimal(choice.amountMinor, digits));
  const [method, setMethod] = useState<string>('Bank transfer');
  const [customMethod, setCustomMethod] = useState(false);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (dialog && !dialog.open) dialog.showModal();
    formTitle.current?.focus();
    return () => {
      if (dialog?.open) dialog.close();
    };
  }, []);
  useEffect(() => { if (save.isError) formError.current?.focus(); }, [save.isError]);

  const originalDigits = currencies.find((row) => row.code === originalCurrency)?.minorUnits ?? digits;
  const amount = minorUnits(entered, originalDigits);
  const exchange = useExchangeReview({ groupId: context.kind === 'group' ? context.id : undefined,
    baseCurrency: currency, originalCurrency, amount: amount?.toString(), date });

  const fullStr = asDecimal(choice.amountMinor, digits);
  const halfMinor = BigInt(choice.amountMinor) / 2n;
  const halfStr = asDecimal(halfMinor.toString(), digits);
  const sameCurrency = originalCurrency === currency;

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (save.isPending || !exchange.canSubmit()) return;
    const base = exchange.quote ? BigInt(exchange.quote.baseAmountMinor) : amount;
    if (amount === null || amount <= 0n || base === null || base > BigInt(choice.amountMinor)) {
      setError('Enter a positive amount within the displayed debt.');
      amountInput.current?.focus();
      return;
    }
    const trimmedMethod = method.trim();
    if (!trimmedMethod) {
      setError('Choose or enter a payment method.');
      return;
    }
    setError('');
    const body = { payerId: choice.payerId, recipientId: choice.recipientId, kind: choice.kind, suggested: false,
      amountMinor: amount.toString(), paidOn: date, method: trimmedMethod,
      ...(exchange.quote ? { originalCurrency, exchangeQuoteId: exchange.quote.id } : {}),
    };
    const signature = JSON.stringify(body);
    if (attempt.current?.signature !== signature) {
      const recovered = recovery?.getPaymentAttempt(accountId, route);
      attempt.current = { signature, key: recovered?.signature === signature ? recovered.key : crypto.randomUUID() };
    }
    const { key } = attempt.current;
    recovery?.rememberPaymentAttempt(accountId, route, signature, key);
    save.mutate({ body, key }, {
      onSuccess: () => {
        recovery?.clearPaymentAttempt(accountId, route, key);
        close();
      },
      onError: (failure) => {
        if (failure instanceof ApiError && failure.status >= 400 && failure.status < 500) {
          recovery?.clearPaymentAttempt(accountId, route, key);
        }
      },
    });
  }

  const action = { REPORT: 'Submit payment report', RECEIPT: 'Save acknowledged receipt', ADMIN_RECEIPT: 'Save guest acknowledgement' }[choice.kind];
  const debtLabel = context.kind === 'direct' ? 'Direct debt' : 'Original debt';

  return (
    <dialog ref={dialogRef} className="app-modal" aria-labelledby={label}
      onCancel={(event) => {
        event.preventDefault();
        if (!save.isPending) close();
      }}
      onClick={(event) => {
        if (event.target === dialogRef.current && !save.isPending) close();
      }}>
      <form aria-labelledby={label} className="app-modal-body payment-editor workspace-form" onSubmit={submit}>
        <header className="app-modal-header">
          <h3 id={label} ref={formTitle} tabIndex={-1} className="panel-title">{action}</h3>
          <button type="button" className="dashboard-close" aria-label="Close payment dialog" disabled={save.isPending} onClick={close}>
            <WorkspaceIcon name="close" />
          </button>
        </header>

        <dl className="payment-context review-panel">
          <div><dt>Ledger</dt><dd>{ledgerTitle}</dd></div>
          <div><dt>Payer</dt><dd>{choice.payer}</dd></div>
          <div><dt>Recipient</dt><dd>{choice.recipient}</dd></div>
          <div><dt>{debtLabel}</dt><dd className="tabular-nums">{currency} {fullStr}</dd></div>
        </dl>

        <fieldset className="min-w-0 space-y-3" disabled={save.isPending}>
          <div className="expense-hero">
            {context.kind === 'group' && (
              <div className="expense-currency-pill">
                <label className="sr-only" htmlFor={`${label}-currency`}>Payment currency</label>
                <select id={`${label}-currency`} disabled={save.isPending} value={originalCurrency} onChange={(event) => {
                  setOriginalCurrency(event.target.value);
                  setEntered(event.target.value === currency ? fullStr : '');
                }}>{currencies.map((item) => <option key={item.code} value={item.code}>{item.code}</option>)}</select>
              </div>
            )}
            <label className="expense-hero-amount">
              <span className="sr-only">Amount ({originalCurrency})</span>
              <input name="amount" required inputMode="decimal" ref={amountInput} placeholder="0.00"
                aria-invalid={!!error} aria-describedby={error ? label + '-amount-error' : undefined}
                value={entered} onChange={(event) => { setError(''); setEntered(event.target.value); }} maxLength={30} />
            </label>
          </div>

          {sameCurrency && (
            <div className="expense-pill-group" role="group" aria-label="Quick amount">
              <button type="button" className="expense-chip" aria-pressed={entered === fullStr}
                onClick={() => { setError(''); setEntered(fullStr); }}>Full ({currency} {fullStr})</button>
              {halfMinor > 0n && (
                <button type="button" className="expense-chip" aria-pressed={entered === halfStr}
                  onClick={() => { setError(''); setEntered(halfStr); }}>50% ({currency} {halfStr})</button>
              )}
              <button type="button" className="expense-chip" aria-pressed={entered !== fullStr && entered !== halfStr}
                onClick={() => { setError(''); setEntered(''); amountInput.current?.focus(); }}>Custom</button>
            </div>
          )}

          <div className="space-y-2">
            <span className="block text-sm font-semibold">Payment date</span>
            <div className="expense-pill-group" role="group" aria-label="Quick date">
              <button type="button" className="expense-chip" aria-pressed={date === todayStr}
                onClick={() => { setDate(todayStr); setShowDatePicker(false); }}>Today</button>
              <button type="button" className="expense-chip" aria-pressed={date === yesterdayStr}
                onClick={() => { setDate(yesterdayStr); setShowDatePicker(false); }}>Yesterday</button>
              <button type="button" className="expense-chip"
                aria-pressed={showDatePicker || (date !== todayStr && date !== yesterdayStr)}
                onClick={() => setShowDatePicker((open) => !open)}>
                {date !== todayStr && date !== yesterdayStr ? date : 'Pick date'}
              </button>
            </div>
            {(showDatePicker || (date !== todayStr && date !== yesterdayStr)) && (
              <label className="block text-sm font-medium">Choose date
                <input className={fieldClass} type="date" required value={date} onChange={(event) => setDate(event.target.value)} />
              </label>
            )}
          </div>

          <div className="space-y-2">
            <span className="block text-sm font-semibold">Payment method</span>
            <div className="expense-pill-group" role="group" aria-label="Quick payment method">
              {PAYMENT_METHODS.map((option) => (
                <button key={option} type="button" className="expense-chip"
                  aria-pressed={!customMethod && method === option}
                  onClick={() => { setCustomMethod(false); setMethod(option); setError(''); }}>
                  {option}
                </button>
              ))}
              <button type="button" className="expense-chip"
                aria-pressed={customMethod}
                onClick={() => { setCustomMethod(true); if (PAYMENT_METHODS.includes(method as (typeof PAYMENT_METHODS)[number])) setMethod(''); }}>
                Other
              </button>
            </div>
            {customMethod && (
              <label className="block text-sm font-medium">Custom method
                <input className={fieldClass} name="method" required maxLength={60} placeholder="e.g. Check, Wire"
                  value={method} onChange={(event) => setMethod(event.target.value)} />
              </label>
            )}
          </div>

          <ExchangeReview state={exchange} baseCurrency={currency} digits={digits} disabled={save.isPending} />
        </fieldset>

        <div className="workspace-action-row modal-actions">
          <button className={actionClass} type="button" disabled={save.isPending} onClick={close}>Cancel</button>
          <button className={`${actionClass} primary-action`} type="submit" disabled={save.isPending || (exchange.foreign && !exchange.quote)}>{action}</button>
        </div>
        {save.isPending && <p role="status">Saving payment…</p>}
        {error && <p id={label + '-amount-error'} className="text-red-900" role="alert">{error}</p>}
        {save.isError && <p ref={formError} tabIndex={-1} role="alert" className="text-red-900">{save.error.message}</p>}
      </form>
    </dialog>
  );
}

function Payment({ payment, accountId, context, money, currencies, detail, ledgerTitle }: {
  payment: SettlementView; accountId: string; context: Context; money: (amount: string) => string; currencies: ExpenseCurrency[]; detail?: boolean; ledgerTitle?: string;
}) {
  const action = useWorkspaceAction(
    accountId,
    (value: PaymentAction) => actOnPayment(context, value),
    [['balances', context.kind, context.id], ['payments', context.kind, context.id], ['groups'], ['dashboard'], ['activity'], ['notifications']],
  );
  const reversalKey = useRef<string | null>(null);
  const title = useId();
  const Heading = detail ? 'h3' : 'h4';
  const link = action.data && 'token' in action.data ? action.data : null;
  const state = { PENDING: 'Pending confirmation', CONFIRMED: 'Confirmed', REJECTED: 'Rejected', WITHDRAWN: 'Withdrawn' }[payment.state];
  const originalDigits = currencies.find((item) => item.code === payment.currency)?.minorUnits;
  const formattedAmount = originalDigits === undefined ? 'Amount unavailable' : asDecimal(payment.amountMinor, originalDigits);
  const reversed = payment.reversals.some((reversal) => reversal.state === 'APPROVED');
  const parties = `${payment.payerName} → ${payment.recipientName}`;
  const confirmation = payment.state === 'CONFIRMED' && (payment.selfConfirmed ? 'Admin acknowledged own payment to guest'
    : ({ RECIPIENT: 'Confirmed by recipient', GUEST_LINK: 'Confirmed by guest', ADMIN: 'Acknowledged by admin' } as Record<string, string>)[payment.resolutionSource ?? '']);
  function control(label: string, activate: (event: MouseEvent<HTMLButtonElement>) => void, primary = false) {
    return <button className={`${actionClass}${primary ? ' primary-action' : ''}`} type="button" disabled={action.isPending}
      aria-label={`${label}: ${parties}`} onClick={activate}>{label}</button>;
  }
  function paymentDecision(decision: 'CONFIRM' | 'REJECT' | 'WITHDRAW', event: MouseEvent<HTMLButtonElement>) {
    const record = event.currentTarget.closest('article');
    action.mutate({ kind: 'payment', id: payment.id, decision }, { onSuccess: () => record?.focus() });
  }
  function requestReversal() {
    reversalKey.current ??= crypto.randomUUID();
    action.mutate({ kind: 'request', id: payment.id, key: reversalKey.current }, { onSuccess: () => { reversalKey.current = null; } });
  }
  return <article tabIndex={-1} aria-labelledby={title} className={detail ? 'workspace-panel surface-stack payment-detail' : 'payment-record'}>
    <header className={detail ? 'receipt-heading' : 'payment-record-heading'}>
      {detail && <><span className="status-tag" data-state={reversed ? 'REVERSED' : payment.state}>
        {reversed ? 'Reversed' : state}</span>
        <p className="statement-amount">{payment.currency} {formattedAmount}</p></>}
      <Heading id={title} className={detail ? 'section-title' : 'font-semibold'}>
        {detail ? `${payment.payerName} paid ${payment.recipientName}` : <Link className="record-link" to={`?payment=${encodeURIComponent(payment.id)}`}>{parties}</Link>}
      </Heading>
      {detail ? <p>{ledgerTitle}</p> : <p className="record-amount">{payment.currency} {formattedAmount}</p>}
    </header>
    {detail && payment.conversion && <p>{money(payment.baseAmountMinor)} · <ConversionDetails quote={payment.conversion} /></p>}
    <p className="payment-record-meta">{!detail && <span className="status-tag" data-state={reversed ? 'REVERSED' : payment.state}>{reversed ? 'Reversed' : confirmation || state}</span>}
      <span><time dateTime={payment.paidOn}>{payment.paidOn}</time>{detail && ` · ${payment.method}`}{detail && payment.suggested && ' · Simplified payment'}</span></p>
    {detail && payment.state === 'CONFIRMED' && !reversed && <p className="success-note" role="status"><WorkspaceIcon name="check" /> Receipt confirmed{confirmation && ` · ${confirmation}`}</p>}
    {payment.state === 'PENDING' && <p className="text-sm text-slate-600">{detail && payment.canConfirm
      ? 'Confirming records a payment you already received.' : 'Balances change only after confirmation.'}</p>}
    {detail && reversed && confirmation && <p>Original payment · {confirmation}</p>}
    <div className="workspace-action-row">
      {payment.canConfirm && control('Confirm receipt', (event) => paymentDecision('CONFIRM', event), detail)}
      {payment.canReject && control('Reject payment', (event) => paymentDecision('REJECT', event))}
      {payment.canWithdraw && control('Withdraw report', (event) => paymentDecision('WITHDRAW', event))}
      {payment.canIssueLink && control('Create guest receipt link', () => action.mutate({ kind: 'link', id: payment.id }))}
      {payment.canRequestReversal && <button className={actionClass} type="button" disabled={action.isPending}
        aria-label={`Request full reversal: ${parties}`}
        onClick={requestReversal}>Request full reversal</button>}
    </div>
    {payment.reversals.filter((reversal) => detail || reversal.state === 'PENDING').map((reversal) => <div key={reversal.id} className="space-y-2 border-t border-neutral-200 pt-2">
      <p>Reversal · {reversal.state.toLowerCase()}
        {detail && reversal.resolutionSource === 'COUNTERPARTY' && ' · Decided by the other party'}
        {detail && reversal.resolutionSource === 'GUEST_LINK' && ' · Decided by guest'}
        {detail && reversal.resolutionSource === 'ADMIN' && ' · Decided by admin'}
      </p>
      <div className="workspace-action-row">
        {reversal.canDecide && control('Approve reversal', () => action.mutate({ kind: 'reversal', id: payment.id, reversalId: reversal.id, decision: 'APPROVE' }))}
        {reversal.canDecide && control('Reject reversal', () => action.mutate({ kind: 'reversal', id: payment.id, reversalId: reversal.id, decision: 'REJECT' }))}
        {reversal.canIssueLink && control('Create guest reversal link', () => action.mutate({ kind: 'link', id: payment.id, reversalId: reversal.id }))}
      </div>
    </div>)}
    {link && <label className="block">Share the guest link directly. It expires in seven days.
      <input aria-label="Guest settlement link" className={fieldClass} readOnly value={`${location.origin}/guest-settlement#token=${link.token}`}
        onFocus={(event) => event.target.select()} /></label>}
    {action.isPending && <p role="status">Updating payment…</p>}
    {action.isError && <p role="alert">{action.error.message} {payment.state === 'PENDING' && 'You can try again.'}</p>}
  </article>;
}

export function signedDecimal(amount: string, digits: number) {
  return amount.startsWith('-') ? `−${asDecimal(amount.slice(1), digits)}` : asDecimal(amount, digits);
}

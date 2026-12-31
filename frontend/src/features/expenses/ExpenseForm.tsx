import { useContext, useEffect, useId, useLayoutEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import type { ExpenseCategory, ExpenseCurrency, ExpenseDetails, ExpenseDraft, ExpenseParticipant } from '../../shared/api/generated/types.gen';
import { ApiError } from '../../shared/api/session';
import { actionClass, fieldClass, useWorkspaceAction } from '../collaboration/workspace';
import { ExchangeReview, useExchangeReview } from '../fx/ExchangeReview';
import type { ExchangeDraft } from '../fx/ExchangeReview';
import { TabRecoveryContext } from '../../app/tab-recovery';
import { WorkspaceIcon } from '../../app/WorkspaceIcon';
import { asDecimal, minorUnits, previewExpense } from './expense-preview';

type FormValues = {
  description: string;
  date: string;
  amount: string;
  categoryCode: string;
  notes: string;
  strategy: ExpenseDraft['strategy'];
  payers: Record<string, string>;
  participants: Record<string, string>;
};

type Attempt = { payload: string; key: string };

export type ExpenseRecovery = {
  currency: string;
  values: FormValues;
  expectedVersion?: number;
  attempt: Attempt | null;
  uncertain: boolean;
  exchange: ExchangeDraft;
};

export type SubmitExpense = (body: ExpenseDraft, key: string, currency: string, expectedVersion: number | undefined) => Promise<ExpenseDetails>;

const CATEGORY_ICON: Record<string, string> = {
  GENERAL: '🧾',
  FOOD: '🍽️',
  FOOD_AND_DRINK: '🍽️',
  GROCERIES: '🛒',
  TRANSPORT: '🚕',
  LODGING: '🏨',
  ENTERTAINMENT: '🎬',
  UTILITIES: '💡',
  SHOPPING: '🛍️',
};

function offsetDate(daysAgo = 0) {
  const date = new Date();
  date.setDate(date.getDate() - daysAgo);
  return [date.getFullYear(), date.getMonth() + 1, date.getDate()].map((part) => String(part).padStart(2, '0')).join('-');
}

function initials(name: string) {
  return name.trim().split(/\s+/).slice(0, 2).map((part) => part[0]?.toUpperCase() ?? '').join('') || '•';
}

function initialValues(expense?: ExpenseDetails, digits = 0): FormValues {
  if (!expense) {
    return { description: '', date: offsetDate(0), amount: '', categoryCode: 'GENERAL', notes: '', strategy: 'EQUAL', payers: {}, participants: {} };
  }
  return {
    description: expense.expense.description,
    date: expense.expense.date,
    amount: asDecimal(expense.expense.amountMinor, digits),
    categoryCode: expense.expense.categoryCode,
    notes: expense.notes ?? '',
    strategy: expense.strategy,
    payers: Object.fromEntries(expense.payers.map((row) => [row.participantId, asDecimal(row.amountMinor, digits)])),
    participants: Object.fromEntries(expense.participants.map((row) => [row.participantId,
      expense.strategy === 'PERCENTAGE' ? row.percentage ?? '' : expense.strategy === 'EXACT' ? asDecimal(row.amountMinor, digits) : '',
    ])),
  };
}

export function ExpenseForm({ accountId, viewerId, people, categories, currencies, baseCurrency, groupId, friendId, initial, recoveryRoute, submitExpense, onSaved, onReload }: {
  accountId: string;
  viewerId?: string;
  people: ExpenseParticipant[];
  categories: ExpenseCategory[];
  currencies: ExpenseCurrency[];
  baseCurrency: string | null;
  groupId?: string;
  friendId?: string;
  initial?: ExpenseDetails;
  recoveryRoute?: string;
  submitExpense: SubmitExpense;
  onSaved: (result: ExpenseDetails) => void;
  onReload: () => void;
}) {
  const formId = useId();
  const recovery = useContext(TabRecoveryContext);
  const [restored] = useState(() => recoveryRoute ? recovery?.getExpense(accountId, recoveryRoute) : null);
  const financialLock = initial?.expense.financiallyLocked ?? false;
  const [currency, setCurrency] = useState(restored?.currency ?? initial?.expense.currency ?? baseCurrency ?? '');
  const digits = currencies.find((item) => item.code === currency)?.minorUnits;
  const [values, setValues] = useState(() => restored?.values ?? initialValues(initial, digits));
  const [showValidation, setShowValidation] = useState(false);
  const [showNotes, setShowNotes] = useState(() => Boolean(restored?.values.notes || initial?.notes));
  const [showDatePicker, setShowDatePicker] = useState(() => {
    const initialDate = restored?.values.date ?? initial?.expense.date;
    return Boolean(initialDate && initialDate !== offsetDate(0) && initialDate !== offsetDate(1));
  });
  const errorRef = useRef<HTMLParagraphElement>(null);
  const payersSection = useRef<HTMLDetailsElement>(null);
  const [expectedVersion] = useState(restored?.expectedVersion ?? initial?.expense.version);
  const attempt = useRef<Attempt | null>(restored?.attempt ?? null);
  const expenseScope = groupId ? ['group', groupId] : friendId ? ['direct', friendId] : [];
  const save = useWorkspaceAction(
    accountId,
    ({ body, key }: { body: ExpenseDraft; key: string }) => submitExpense(body, key, currency, expectedVersion),
    expenseScope.length
      ? [
        ['expenses', ...expenseScope],
        ['expense', ...expenseScope],
        ['balances', ...expenseScope],
        ['expense-context', ...expenseScope],
        ['groups'],
        ['dashboard'],
        ['activity'],
        ['notifications'],
      ]
      : undefined,
  );
  const preview = digits === undefined ? null : previewExpense(values, digits);
  const yourShare = preview?.ok ? preview.shares.find((row) => row.participantId === viewerId)?.minor : undefined;
  const yourPayment = preview?.ok ? preview.payers.find((row) => row.participantId === viewerId)?.amountMinor : undefined;
  const position = yourShare === undefined && yourPayment === undefined ? null : BigInt(yourPayment ?? '0') - BigInt(yourShare ?? '0');
  const exchange = useExchangeReview({ groupId, friendId, baseCurrency: baseCurrency ?? '', originalCurrency: currency,
    amount: digits === undefined ? undefined : minorUnits(values.amount, digits)?.toString(), date: values.date,
    draft: restored?.exchange,
    initial: initial?.conversion ? { quote: initial.conversion, date: initial.expense.date } : undefined });
  const validationError = showValidation && !preview?.ok
    ? preview?.message ?? 'Choose an expense currency.' : undefined;
  const payers = people.filter((person) => Object.hasOwn(values.payers, person.id));
  const shares = Object.keys(values.participants).length;
  const validAmount = digits === undefined ? null : minorUnits(values.amount, digits);
  const fullAmountPayer = payers.length === 1 && validAmount !== null && validAmount > 0n ? payers[0] : undefined;
  const [multiplePayers, setMultiplePayers] = useState(() => !!initial || !!restored);
  const [choosePeople, setChoosePeople] = useState(() => !!initial || !!restored);
  const sameShare = preview?.ok && preview.shares.every((share) => share.minor === preview.shares[0]?.minor)
    ? preview.shares[0]?.minor : undefined;
  const splitMethod = { EQUAL: 'Equal', EXACT: 'Exact amounts', PERCENTAGE: 'Percentages' }[values.strategy];
  const uncertain = !!restored?.uncertain || (save.isError && (!(save.error instanceof ApiError) || save.error.status === 0 || save.error.status >= 500));
  const changedVersion = expectedVersion !== initial?.expense.version;
  const message = changedVersion ? 'This expense changed while the draft was offline. Reload the saved expense before editing it again.'
    : save.error?.message ?? validationError;
  const todayStr = offsetDate(0);
  const yesterdayStr = offsetDate(1);

  const payerSum = digits === undefined ? 0n : Object.values(values.payers).reduce((sum, val) => sum + (minorUnits(val, digits) ?? 0n), 0n);
  const payerRemaining = validAmount === null ? null : validAmount - payerSum;

  const exactRemaining = values.strategy === 'EXACT' && digits !== undefined && validAmount !== null
    ? validAmount - Object.values(values.participants).reduce((sum, val) => sum + (minorUnits(val, digits) ?? 0n), 0n)
    : null;
  const percentRemaining = values.strategy === 'PERCENTAGE'
    ? 100_000_000n - Object.values(values.participants).reduce((sum, val) => sum + (minorUnits(val, 6) ?? 0n), 0n)
    : null;

  useEffect(() => {
    if (recoveryRoute) recovery?.clearExpense(accountId, recoveryRoute);
  }, [accountId, recovery, recoveryRoute]);

  useLayoutEffect(() => {
    if (!recovery || !recoveryRoute) return;
    const store = recovery;
    const route = recoveryRoute;
    function keepDraft() {
      store.setExpense(accountId, route, {
        currency, values, expectedVersion, attempt: attempt.current, exchange: exchange.draft,
        uncertain: uncertain || save.isPending,
      });
    }
    window.addEventListener('offline', keepDraft);
    return () => window.removeEventListener('offline', keepDraft);
  }, [accountId, currency, exchange.draft, expectedVersion, recovery, recoveryRoute, save.isPending, uncertain, values]);

  useEffect(() => {
    if (message) errorRef.current?.focus();
  }, [message]);

  const baseDigits = currencies.find((item) => item.code === baseCurrency)?.minorUnits ?? 0;
  const stale = changedVersion || (save.error instanceof ApiError && save.error.type === 'urn:expense-sharing:problem:stale-expense');

  function change<K extends keyof FormValues>(field: K, value: FormValues[K]) {
    setShowValidation(false);
    setValues((current) => {
      if (field === 'amount' && !multiplePayers && typeof value === 'string') {
        return { ...current, amount: value, payers: Object.fromEntries(Object.keys(current.payers).map((id) => [id, value])) };
      }
      return { ...current, [field]: value };
    });
  }

  function toggle(field: 'payers' | 'participants', id: string, selected: boolean) {
    const allocation = { ...values[field] };
    if (selected) allocation[id] = '';
    else delete allocation[id];
    change(field, allocation);
  }

  function strategy(value: ExpenseDraft['strategy']) {
    setShowValidation(false);
    setValues((current) => ({ ...current, strategy: value,
      participants: Object.fromEntries(Object.keys(current.participants).map((id) => [id, ''])),
    }));
  }

  function choosePayer(id: string) {
    change('payers', id === '' ? {} : { [id]: values.amount });
  }

  function selectEveryone() {
    change('participants', Object.fromEntries(
      people.map((person) => [person.id, values.participants[person.id] ?? '']),
    ));
    setChoosePeople(values.strategy !== 'EQUAL');
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (save.isPending || stale || !exchange.canSubmit()) return;
    if (!preview?.ok) {
      setShowValidation(true);
      setChoosePeople(true);
      if (payersSection.current) payersSection.current.open = true;
      return;
    }
    const body: ExpenseDraft = { description: values.description.trim(), date: values.date, amountMinor: preview.total,
      categoryCode: values.categoryCode, notes: values.notes, strategy: values.strategy,
      payers: preview.payers, participants: preview.participants,
      ...(exchange.quote ? { originalCurrency: currency, exchangeQuoteId: exchange.quote.id } : {}),
    };
    const payload = JSON.stringify({ body, currency, expectedVersion });
    if (attempt.current?.payload !== payload) attempt.current = { payload, key: crypto.randomUUID() };
    save.mutate({ body, key: attempt.current.key }, { onSuccess: onSaved });
  }

  const totalBig = preview?.ok ? BigInt(preview.total) : 0n;

  return (
    <form className="workspace-columns expense-editor" aria-label="Expense details and split" onSubmit={submit}>
      <div className="workspace-panel expense-entry-main">
        {financialLock && <p className="status-note">Financial details are locked. You can edit the description, category and notes.</p>}
        <fieldset disabled={save.isPending} className="workspace-form expense-step" aria-labelledby={`${formId}-details`}>
          <h3 className="panel-title" id={`${formId}-details`}>What was it?</h3>

          <div className="expense-hero">
            {(baseCurrency === null || groupId || friendId) && (
              <div className="expense-currency-pill">
                <label className="sr-only" htmlFor={`${formId}-currency`}>{baseCurrency === null ? 'Base currency' : 'Expense currency'}</label>
                <select id={`${formId}-currency`} disabled={financialLock} required value={currency}
                  onChange={(event) => setCurrency(event.target.value)}>
                  <option value="" disabled>—</option>
                  {currencies.map((item) => <option key={item.code} value={item.code}>{item.code}</option>)}
                </select>
              </div>
            )}
            <label className="expense-hero-amount">
              <span className="sr-only">Expense amount{currency && ` (${currency})`}</span>
              <input disabled={financialLock} inputMode="decimal" required maxLength={25} value={values.amount}
                placeholder="0.00" aria-describedby={validationError ? `${formId}-error` : undefined}
                onChange={(event) => change('amount', event.target.value)} />
            </label>
          </div>

          <label className="block expense-title-field">
            <span className="sr-only">Description</span>
            <input className={fieldClass} required maxLength={160} value={values.description}
              placeholder="What did you pay for? e.g. Dinner after the train" onChange={(event) => change('description', event.target.value)} />
          </label>

          <div className="expense-meta-bar">
            <div className="expense-pill-group" role="group" aria-label="Quick date">
              <button type="button" className="expense-chip" disabled={financialLock}
                aria-pressed={values.date === todayStr}
                onClick={() => { change('date', todayStr); setShowDatePicker(false); }}>Today</button>
              <button type="button" className="expense-chip" disabled={financialLock}
                aria-pressed={values.date === yesterdayStr}
                onClick={() => { change('date', yesterdayStr); setShowDatePicker(false); }}>Yesterday</button>
              <button type="button" className="expense-chip" disabled={financialLock}
                aria-pressed={showDatePicker || (values.date !== todayStr && values.date !== yesterdayStr)}
                onClick={() => setShowDatePicker((open) => !open)}>
                {values.date !== todayStr && values.date !== yesterdayStr ? values.date : 'Pick date'}
              </button>
            </div>
            <button type="button" className="expense-chip expense-note-toggle"
              aria-expanded={showNotes}
              onClick={() => setShowNotes((open) => !open)}>
              {showNotes || values.notes ? 'Note' : '+ Add note'}
            </button>
          </div>

          {(showDatePicker || financialLock || (values.date !== todayStr && values.date !== yesterdayStr)) && (
            <label className="block text-sm font-medium">Expense date
              <input className={fieldClass} disabled={financialLock} required type="date" value={values.date}
                onChange={(event) => change('date', event.target.value)} />
            </label>
          )}

          {categories.length > 0 && (
            <div className="expense-categories" role="group" aria-label="Category">
              {categories.map((category) => {
                const active = values.categoryCode === category.code;
                const icon = CATEGORY_ICON[category.code] ?? '🏷️';
                return (
                  <button key={category.code} type="button" className="expense-chip expense-category-chip"
                    aria-pressed={active} onClick={() => change('categoryCode', category.code)}>
                    <span aria-hidden="true">{icon}</span>{category.label}
                  </button>
                );
              })}
            </div>
          )}

          {showNotes && (
            <label className="block text-sm font-medium">Notes
              <textarea className={fieldClass} maxLength={2000} rows={2} value={values.notes}
                placeholder="Add receipt link, bill details, or a reminder…"
                onChange={(event) => change('notes', event.target.value)} />
            </label>
          )}
        </fieldset>

        <section className="expense-step expense-allocation">
          <h3 className="panel-title expense-step-heading" id={`${formId}-payers`}>
            Who paid?
            <small>
              {payers.length === 1 ? payers[0]?.displayName : `${payers.length} selected`}
              {multiplePayers && payerRemaining !== null && digits !== undefined && payers.length > 0 && (
                <span className={`expense-balance-pill${payerRemaining === 0n ? ' is-balanced' : ''}`}>
                  {payerRemaining === 0n ? 'Balanced' : `${currency} ${asDecimal((payerRemaining < 0n ? -payerRemaining : payerRemaining).toString(), digits)} ${payerRemaining > 0n ? 'left' : 'over'}`}
                </span>
              )}
            </small>
          </h3>
          <fieldset disabled={save.isPending || financialLock} className="expense-allocation-fields" aria-labelledby={`${formId}-payers`}>
            {!multiplePayers && (
              <>
                <div className="expense-people-chips">
                  {people.map((person) => {
                    const selected = payers[0]?.id === person.id;
                    return (
                      <button key={person.id} type="button" className={`expense-person-chip${selected ? ' is-selected' : ''}`}
                        aria-pressed={selected} onClick={() => choosePayer(person.id)}>
                        <span className="expense-chip-avatar" data-initials={initials(person.displayName)} aria-hidden="true" />
                        <span>{person.id === viewerId ? 'You' : person.displayName}</span>
                      </button>
                    );
                  })}
                </div>
                <button className="expense-text-action" type="button" onClick={() => setMultiplePayers(true)}>
                  Multiple people paid
                </button>
              </>
            )}
            {multiplePayers && (
              <details className="expense-section" ref={payersSection} open>
                <summary>Payers</summary>
                {!initial && payers.length <= 1 && (
                  <button className="expense-text-action" type="button" onClick={() => {
                    choosePayer(payers.length === 1 ? payers[0]?.id ?? '' : '');
                    setMultiplePayers(false);
                  }}>One person paid</button>
                )}
                {fullAmountPayer && values.payers[fullAmountPayer.id] !== values.amount && (
                  <button className={actionClass} type="button"
                    onClick={() => change('payers', { [fullAmountPayer.id]: values.amount })}>
                    Use full amount for {fullAmountPayer.displayName}
                  </button>
                )}
                <div className="expense-people-list">
                  {people.map((person) => {
                    const checked = Object.hasOwn(values.payers, person.id);
                    return (
                      <div key={person.id} className={`expense-person-row${checked ? ' is-checked' : ''}`}>
                        <label className="expense-person-label">
                          <input type="checkbox" name="payer" checked={checked}
                            onChange={(event) => toggle('payers', person.id, event.target.checked)} />
                          <span className="expense-chip-avatar" data-initials={initials(person.displayName)} aria-hidden="true" />
                          <span>{person.displayName}<small aria-hidden="true">{person.id === viewerId ? 'You' : ''}</small></span>
                          <span className="sr-only"> paid</span>
                        </label>
                        {checked && (
                          <input className={`${fieldClass} expense-person-amount`} aria-label={`Amount paid by ${person.displayName}`}
                            aria-describedby={validationError ? `${formId}-error` : undefined}
                            inputMode="decimal" placeholder={currency || 'Amount'} maxLength={25} value={values.payers[person.id]}
                            onChange={(event) => change('payers', { ...values.payers, [person.id]: event.target.value })} />
                        )}
                      </div>
                    );
                  })}
                </div>
              </details>
            )}
          </fieldset>
        </section>

        <section className="expense-step expense-allocation">
          <h3 className="panel-title expense-step-heading" id={`${formId}-participants`}>
            Who’s splitting it?
            <small>
              {splitMethod} · {shares} selected
              {exactRemaining !== null && digits !== undefined && shares > 0 && (
                <span className={`expense-balance-pill${exactRemaining === 0n ? ' is-balanced' : ''}`}>
                  {exactRemaining === 0n ? 'Balanced' : `${currency} ${asDecimal((exactRemaining < 0n ? -exactRemaining : exactRemaining).toString(), digits)} ${exactRemaining > 0n ? 'left' : 'over'}`}
                </span>
              )}
              {percentRemaining !== null && shares > 0 && (
                <span className={`expense-balance-pill${percentRemaining === 0n ? ' is-balanced' : ''}`}>
                  {percentRemaining === 0n ? '100%' : `${asDecimal((percentRemaining < 0n ? -percentRemaining : percentRemaining).toString(), 6).replace(/\.?0+$/, '')}% ${percentRemaining > 0n ? 'left' : 'over'}`}
                </span>
              )}
            </small>
          </h3>
          <fieldset disabled={save.isPending || financialLock} className="expense-allocation-fields" aria-labelledby={`${formId}-participants`}>
            <div className="expense-split-toolbar">
              <div className="expense-shortcuts">
                <button className="expense-chip" type="button" aria-pressed={!choosePeople && shares === people.length && shares > 0}
                  disabled={people.length === 0} onClick={selectEveryone}>Everyone</button>
                <button className="expense-chip" type="button" aria-pressed={choosePeople}
                  onClick={() => setChoosePeople(!choosePeople)}>Choose people</button>
              </div>
              <div className="expense-segmented" role="group" aria-label="Split method">
                {(['EQUAL', 'EXACT', 'PERCENTAGE'] as const).map((option) => (
                  <button key={option} type="button" aria-pressed={values.strategy === option}
                    onClick={() => {
                      strategy(option);
                      if (option !== 'EQUAL') setChoosePeople(true);
                    }}>
                    {option === 'EQUAL' ? 'Equal' : option === 'EXACT' ? 'Exact' : '%'}
                  </button>
                ))}
              </div>
            </div>

            {choosePeople && (
              <div className="expense-people-list">
                {people.map((person) => {
                  const checked = Object.hasOwn(values.participants, person.id);
                  return (
                    <div key={person.id} className={`expense-person-row${checked ? ' is-checked' : ''}`}>
                      <label className="expense-person-label">
                        <input type="checkbox" name="split-participant" checked={checked}
                          onChange={(event) => toggle('participants', person.id, event.target.checked)} />
                        <span className="expense-chip-avatar" data-initials={initials(person.displayName)} aria-hidden="true" />
                        <span className="sr-only">Split with </span>
                        <span>{person.displayName}<small aria-hidden="true">{person.id === viewerId ? 'You' : ''}</small></span>
                      </label>
                      {values.strategy !== 'EQUAL' && checked && (
                        <input className={`${fieldClass} expense-person-amount`}
                          aria-label={`${values.strategy === 'EXACT' ? 'Share amount for' : 'Percentage for'} ${person.displayName}`}
                          aria-describedby={validationError ? `${formId}-error` : undefined}
                          inputMode="decimal" placeholder={values.strategy === 'PERCENTAGE' ? '%' : currency || 'Amount'}
                          maxLength={25} value={values.participants[person.id]}
                          onChange={(event) => change('participants', { ...values.participants, [person.id]: event.target.value })} />
                      )}
                    </div>
                  );
                })}
              </div>
            )}
          </fieldset>
        </section>
      </div>

      <div className="expense-review workspace-panel">
        <section aria-labelledby={`${formId}-preview`} className="expense-review-section">
          <h3 id={`${formId}-preview`} className="panel-title icon-heading"><WorkspaceIcon name="receipt" />Split preview</h3>
          {preview?.ok && digits !== undefined ? (
            <>
              <div className="expense-review-total">
                <span>Total expense</span><strong>{currency} {asDecimal(preview.total, digits)}</strong>
              </div>
              <p className="expense-review-method">
                {preview.payers.length === 1 && preview.payers[0]?.participantId === viewerId && 'You paid · '}
                {preview.shares.length} {preview.shares.length === 1 ? 'person' : 'people'}
                {sameShare !== undefined ? ` · ${currency} ${asDecimal(sameShare, digits)} each` : ` · ${splitMethod}`}
              </p>
              <ul className="expense-review-shares expense-bar-list">
                {preview.shares.map((row, index) => {
                  const pct = totalBig > 0n ? Number((BigInt(row.minor) * 1000n) / totalBig) / 10 : 0;
                  const personName = people.find((person) => person.id === row.participantId)?.displayName ?? '';
                  return (
                    <li key={row.participantId} className="expense-bar-item">
                      <div className="expense-bar-head">
                        <span>{personName}</span>
                        <span className="record-amount">{currency} {asDecimal(row.minor, digits)}</span>
                      </div>
                      <div className="expense-bar-track" aria-hidden="true">
                        <span className="expense-bar-fill" data-tone={index % 4} style={{ width: `${Math.min(100, Math.max(0, pct))}%` }} />
                      </div>
                    </li>
                  );
                })}
              </ul>
              {position !== null && (
                <div className="split-summary">
                  <p><span>Your share</span><strong>{currency} {asDecimal(yourShare ?? '0', digits)}</strong></p>
                  <p className={position > 0n ? 'is-owed' : position < 0n ? 'is-owe' : undefined}>
                    <span>{position > 0n ? 'Others owe you' : position < 0n ? 'You owe' : 'Even split for you'}</span>
                    <strong>{currency} {asDecimal((position < 0n ? -position : position).toString(), digits)}</strong>
                  </p>
                </div>
              )}
            </>
          ) : <p className="expense-form-hint">{preview && !preview.ok ? preview.message : 'Choose a base currency.'}</p>}
        </section>

        {preview?.ok && digits !== undefined && (
          <section className="expense-review-section" aria-label="Payer contributions">
            <h4 className="font-semibold">Paid by</h4>
            <ul className="expense-review-shares">
              {preview.payers.map((row) => (
                <li key={row.participantId}>
                  <span>{people.find((person) => person.id === row.participantId)?.displayName}</span>
                  <span className="record-amount">{currency} {asDecimal(row.amountMinor, digits)}</span>
                </li>
              ))}
            </ul>
          </section>
        )}

        <ExchangeReview state={exchange} baseCurrency={baseCurrency ?? ''} digits={baseDigits} disabled={financialLock || save.isPending} />
        <div className="expense-submit">
          <button className={`${actionClass} primary-action`} type="submit" disabled={save.isPending || stale || (exchange.foreign && !exchange.quote)}>
            {save.isPending ? 'Saving…' : 'Save expense'}
          </button>
        </div>
        {save.isPending && <p role="status">Saving expense…</p>}
        {restored && <p role="status">Draft restored.</p>}
        {uncertain && <p role="status">The previous save may have gone through. Check the ledger before retrying.</p>}
        {message && <p id={`${formId}-error`} ref={errorRef} tabIndex={-1} role="alert" className="font-medium text-red-900">{message}</p>}
        {stale && <button className={actionClass} type="button" onClick={onReload}>Discard draft and reload expense</button>}
      </div>
    </form>
  );
}

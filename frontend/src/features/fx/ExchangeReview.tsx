import { useMutation } from '@tanstack/react-query';
import { useEffect, useId, useState } from 'react';
import { reviewDirectExchangeQuote, reviewExchangeQuote } from '../../shared/api/generated/sdk.gen';
import type { ExchangeQuote, ExchangeQuoteRequest } from '../../shared/api/generated/types.gen';
import { csrfHeaders, options, requireData } from '../../shared/api/session';
import { actionClass, fieldClass } from '../collaboration/workspace';
import { asDecimal, minorUnits } from '../expenses/expense-preview';

export type ExchangeDraft = {
  method: ExchangeQuoteRequest['method'];
  customRate: string;
  actual: string;
  reuse: boolean;
  reviewed?: { key: string; quote: ExchangeQuote };
};

export function useExchangeReview({ groupId, friendId, baseCurrency, originalCurrency, amount, date, initial, draft }: {
  groupId?: string; friendId?: string; baseCurrency: string; originalCurrency: string; amount?: string; date: string;
  initial?: { quote: ExchangeQuote; date: string };
  draft?: ExchangeDraft;
}) {
  const [method, setMethod] = useState<ExchangeQuoteRequest['method']>(draft?.method ?? initial?.quote.method ?? 'AUTOMATIC');
  const [customRate, setCustomRate] = useState(draft?.customRate ?? '');
  const [actual, setActual] = useState(draft?.actual ?? '');
  const [reuse, setReuse] = useState(draft?.reuse ?? true);
  const [reviewed, setReviewed] = useState(draft?.reviewed);
  const [expiredId, setExpiredId] = useState<string>();
  const key = JSON.stringify([originalCurrency, amount, date, method, customRate, actual]);
  const foreign = !!(groupId || friendId) && !!baseCurrency && !!originalCurrency && originalCurrency !== baseCurrency;
  const activeReview = foreign && reviewed?.key === key ? reviewed.quote : undefined;
  const expiresAt = activeReview ? Date.parse(activeReview.expiresAt) : undefined;
  const expired = !!activeReview && expiredId === activeReview.id;
  const booked = foreign && reuse && initial && initial.quote.originalCurrency === originalCurrency
    && initial.quote.originalAmountMinor === amount && initial.date === date ? initial.quote : undefined;
  const quote = activeReview ? (expired ? undefined : activeReview) : booked;

  useEffect(() => {
    if (!activeReview || expiresAt === undefined) return;
    const id = activeReview.id;
    const deadline = expiresAt;
    function checkExpiry() {
      if (!Number.isFinite(deadline) || deadline <= Date.now()) setExpiredId(id);
    }
    const timer = window.setTimeout(checkExpiry, Math.max(0, (deadline || 0) - Date.now()));
    document.addEventListener('visibilitychange', checkExpiry);
    window.addEventListener('online', checkExpiry);
    return () => {
      window.clearTimeout(timer);
      document.removeEventListener('visibilitychange', checkExpiry);
      window.removeEventListener('online', checkExpiry);
    };
  }, [activeReview, expiresAt]);

  function canSubmit() {
    return !foreign || (!!quote && (expiresAt === undefined || expiresAt > Date.now()));
  }
  const request = useMutation({
    mutationFn: async ({ body }: { body: ExchangeQuoteRequest; key: string }) => {
      const request = { ...options, body, headers: await csrfHeaders() };
      if (groupId) return requireData(await reviewExchangeQuote({ ...request, path: { groupId } }));
      if (friendId) return requireData(await reviewDirectExchangeQuote({ ...request, path: { friendId } }));
      throw new Error('This ledger does not support conversion.');
    },
    onSuccess: (result, variables) => {
      setExpiredId(Date.parse(result.expiresAt) > Date.now() ? undefined : result.id);
      setReviewed({ key: variables.key, quote: result });
    },
  });

  function review(digits: number) {
    if (!amount || !date) return;
    const actualBaseAmountMinor = method === 'ACTUAL' ? minorUnits(actual, digits)?.toString() : undefined;
    if (method === 'ACTUAL' && actualBaseAmountMinor === undefined) return;
    request.mutate({ key, body: { originalCurrency, transactionDate: date, originalAmountMinor: amount, method,
      ...(method === 'CUSTOM' ? { customRate } : {}),
      ...(actualBaseAmountMinor === undefined ? {} : { actualBaseAmountMinor }),
    } });
  }

  function change<T>(setter: (value: T) => void, value: T) {
    setReuse(false);
    setReviewed(undefined);
    request.reset();
    setter(value);
  }

  return { foreign, quote, expired, canSubmit, method, customRate, actual, review,
    draft: { method, customRate, actual, reuse, reviewed },
    canReview: !!amount && BigInt(amount) > 0n && !!date,
    pending: request.isPending, error: request.variables?.key === key ? request.error : null,
    setMethod: (value: ExchangeQuoteRequest['method']) => change(setMethod, value),
    setCustomRate: (value: string) => change(setCustomRate, value),
    setActual: (value: string) => change(setActual, value),
  };
}

export function ExchangeReview({ state, baseCurrency, digits, disabled }: {
  state: ReturnType<typeof useExchangeReview>; baseCurrency: string; digits: number; disabled?: boolean;
}) {
  const methodId = useId();
  if (!state.foreign) return null;
  return <fieldset disabled={disabled || state.pending} className="space-y-2 border-t border-neutral-200 pt-3">
    <legend className="font-semibold">Currency conversion</legend>
    {!disabled && <>
      <div className="space-y-2">
        <span id={methodId} className="block text-sm font-semibold">Conversion method</span>
        <div className="expense-segmented fx-segmented" role="group" aria-labelledby={methodId}>
          {([
            ['AUTOMATIC', 'Automatic'],
            ['CUSTOM', 'Custom rate'],
            ['ACTUAL', 'Actual paid'],
          ] as const).map(([value, label]) => (
            <button key={value} type="button" aria-pressed={state.method === value}
              onClick={() => state.setMethod(value)}>
              {label}
            </button>
          ))}
        </div>
      </div>
      {state.method === 'CUSTOM' && <label className="block">Base currency per 1 foreign unit
        <input className={fieldClass} inputMode="decimal" maxLength={37} value={state.customRate}
          onChange={(event) => state.setCustomRate(event.target.value)} />
      </label>}
      {state.method === 'ACTUAL' && <label className="block">Actual amount paid ({baseCurrency})
        <input className={fieldClass} inputMode="decimal" maxLength={25} value={state.actual}
          onChange={(event) => state.setActual(event.target.value)} />
      </label>}
      <button className={actionClass} type="button" disabled={!state.canReview ||
          (state.method === 'CUSTOM' && !state.customRate) ||
          (state.method === 'ACTUAL' && (minorUnits(state.actual, digits) ?? 0n) <= 0n)}
        onClick={() => state.review(digits)}>{state.pending ? 'Checking conversion…' : state.expired ? 'Review new conversion' : 'Review conversion'}</button>
    </>}
    {state.expired && <p role="alert">This conversion quote expired. Review a new conversion before saving.</p>}
    {state.quote && <p role="status">Reviewed amount {baseCurrency} {asDecimal(state.quote.baseAmountMinor, digits)}.
      {' '}<ConversionDetails quote={state.quote} /></p>}
    {state.error && <p role="alert">{state.error.message}</p>}
  </fieldset>;
}

export function ConversionDetails({ quote }: { quote: ExchangeQuote }) {
  const label = { AUTOMATIC: quote.provider ?? 'Automatic rate', CUSTOM: 'Custom rate', ACTUAL: 'Actual amount paid' }[quote.method];
  const rate = quote.method === 'ACTUAL' ? 'implied rate' : 'rate';
  return <span>{label}{quote.cached ? ' · Cached' : ''}{quote.rateDate ? ' · Effective ' + quote.rateDate : ''}
    {' · '}{rate} {quote.rate} {quote.baseCurrency} per {quote.originalCurrency}</span>;
}

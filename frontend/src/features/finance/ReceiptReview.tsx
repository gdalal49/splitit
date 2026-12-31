import { Link, useLocation } from 'react-router';
import { WorkspaceIcon } from '../../app/WorkspaceIcon';
import type { ExpenseCurrency, SettlementView } from '../../shared/api/generated/types.gen';
import { actionClass } from '../collaboration/workspace';
import { asDecimal } from '../expenses/expense-preview';
import type { Context } from './finance-api';

type ReviewPayment = Pick<SettlementView, 'id' | 'payerName' | 'currency' | 'amountMinor'> & {
  minorUnits?: number;
};

export function ReceiptReview({ context, name, payment, currencies = [] }: {
  context: Context; name?: string; payment: ReviewPayment; currencies?: ExpenseCurrency[];
}) {
  const { pathname, search } = useLocation();
  const digits = payment.minorUnits ?? currencies.find((item) => item.code === payment.currency)?.minorUnits;
  const amount = digits === undefined ? '' : ` ${payment.currency} ${asDecimal(payment.amountMinor, digits)}`;
  const root = context.kind === 'group' ? 'groups' : 'friends';
  return <aside className="receipt-review">
    <span className="record-icon"><WorkspaceIcon name="clock" /></span>
    <div><strong>{payment.payerName} reported a payment{amount}</strong><small>Pending confirmation{name && ` · ${name}`}</small></div>
    <Link className={`${actionClass} review-action`} to={`/${root}/${context.id}/balances?payment=${encodeURIComponent(payment.id)}`}
      state={{ returnTo: pathname + search }}>Review receipt</Link>
  </aside>;
}

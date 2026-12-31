import { createContext } from 'react';
import type { ExpenseRecovery } from '../features/expenses/ExpenseForm';

export function createTabRecovery() {
  let guestPayment: string | null = null;
  let guestClaim: { accountId: string; token: string } | null = null;
  let expense: { accountId: string; route: string; draft: ExpenseRecovery } | null = null;
  const paymentAttempts = new Map<string, { accountId: string; signature: string; key: string }>();
  return {
    getPayment: () => guestPayment,
    setPayment: (token: string | null) => { guestPayment = token; },
    getClaim: (accountId: string) => guestClaim?.accountId === accountId ? guestClaim.token : null,
    setClaim: (accountId: string, token: string | null) => { guestClaim = token ? { accountId, token } : null; },
    getExpense: (accountId: string, route: string) =>
      expense?.accountId === accountId && expense.route === route ? expense.draft : null,
    setExpense: (accountId: string, route: string, draft: ExpenseRecovery) => { expense = { accountId, route, draft }; },
    clearExpense: (accountId: string, route: string) => {
      if (expense?.accountId === accountId && expense.route === route) expense = null;
    },
    getPaymentAttempt: (accountId: string, route: string) => {
      const attempt = paymentAttempts.get(route);
      return attempt?.accountId === accountId ? attempt : undefined;
    },
    rememberPaymentAttempt: (accountId: string, route: string, signature: string, key: string) => {
      paymentAttempts.set(route, { accountId, signature, key });
    },
    clearPaymentAttempt: (accountId: string, route: string, key: string) => {
      const attempt = paymentAttempts.get(route);
      if (attempt?.accountId === accountId && attempt.key === key) paymentAttempts.delete(route);
    },
    retainAccount: (accountId?: string) => {
      if (guestClaim?.accountId !== accountId) guestClaim = null;
      if (expense?.accountId !== accountId) expense = null;
      for (const [route, attempt] of paymentAttempts) {
        if (attempt.accountId !== accountId) paymentAttempts.delete(route);
      }
    },
  };
}

export const TabRecoveryContext = createContext<ReturnType<typeof createTabRecovery> | null>(null);

import {
  createDirectExpense, createGroupExpense, editDirectExpense, editGroupExpense, getDirectExpense,
  getDirectExpenseContext, getGroup, getGroupExpense, listDirectExpenses, listGroupExpenses,
} from '../../shared/api/generated/sdk.gen';
import type { ExpenseDraft } from '../../shared/api/generated/types.gen';
import { csrfHeaders, options, requireData } from '../../shared/api/session';

export type ExpenseContext = { kind: 'group' | 'direct'; id: string };

export async function loadExpenseContext(context: ExpenseContext, signal: AbortSignal) {
  if (context.kind === 'group') {
    const group = requireData(await getGroup({ ...options, signal, path: { groupId: context.id } }));
    return { title: group.group.name, baseCurrency: group.group.baseCurrency, people: group.participants, canWrite: !group.group.archived };
  }
  const direct = requireData(await getDirectExpenseContext({ ...options, signal, path: { friendId: context.id } }));
  return { title: direct.friend.displayName, baseCurrency: direct.baseCurrency,
    people: direct.participants.map((person) => ({ ...person, active: true })), canWrite: direct.canWrite };
}

export async function loadExpenses(context: ExpenseContext, cursor: string | null, signal: AbortSignal) {
  const request = { ...options, signal, query: cursor ? { cursor } : undefined };
  return requireData(context.kind === 'group'
    ? await listGroupExpenses({ ...request, path: { groupId: context.id } })
    : await listDirectExpenses({ ...request, path: { friendId: context.id } }));
}

export async function loadExpense(context: ExpenseContext, expenseId: string, signal: AbortSignal) {
  return requireData(context.kind === 'group'
    ? await getGroupExpense({ ...options, signal, path: { groupId: context.id, expenseId } })
    : await getDirectExpense({ ...options, signal, path: { friendId: context.id, expenseId } }));
}

export async function writeExpense(context: ExpenseContext, draft: ExpenseDraft, key: string, currency: string,
  edit?: { expenseId: string; expectedVersion: number }) {
  const request = { ...options, headers: { ...await csrfHeaders(), 'Idempotency-Key': key } };
  if (edit) {
    const { expenseId, expectedVersion } = edit;
    const body = { expectedVersion, expense: draft };
    return requireData(context.kind === 'group'
      ? await editGroupExpense({ ...request, body, path: { groupId: context.id, expenseId } })
      : await editDirectExpense({ ...request, body, path: { friendId: context.id, expenseId } }));
  }
  return requireData(context.kind === 'group'
    ? await createGroupExpense({ ...request, body: draft, path: { groupId: context.id } })
    : await createDirectExpense({ ...request, body: { ...(!draft.exchangeQuoteId && { baseCurrency: currency }), expense: draft }, path: { friendId: context.id } }));
}

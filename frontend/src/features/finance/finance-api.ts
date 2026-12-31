import * as api from '../../shared/api/generated/sdk.gen';
import type { SettlementReport } from '../../shared/api/generated/types.gen';
import { csrfHeaders, options, requireData } from '../../shared/api/session';

export type Context = { kind: 'group' | 'direct'; id: string };

export async function loadBalances(context: Context, signal: AbortSignal) {
  const request = { ...options, signal };
  return requireData(context.kind === 'group'
    ? await api.getGroupBalances({ ...request, path: { groupId: context.id } })
    : await api.getDirectBalances({ ...request, path: { friendId: context.id } }));
}

export async function loadPayments(context: Context, signal: AbortSignal) {
  const request = { ...options, signal };
  return requireData(context.kind === 'group'
    ? await api.listGroupSettlements({ ...request, path: { groupId: context.id } })
    : await api.listDirectSettlements({ ...request, path: { friendId: context.id } }));
}

export async function recordPayment(context: Context, body: SettlementReport, key: string) {
  const request = { ...options, body, headers: { ...await csrfHeaders(), 'Idempotency-Key': key } };
  return requireData(context.kind === 'group'
    ? await api.recordGroupSettlement({ ...request, path: { groupId: context.id } })
    : await api.recordDirectSettlement({ ...request, path: { friendId: context.id } }));
}

export type PaymentAction =
  | { kind: 'payment'; id: string; decision: 'CONFIRM' | 'REJECT' | 'WITHDRAW' }
  | { kind: 'request'; id: string; key: string }
  | { kind: 'reversal'; id: string; reversalId: string; decision: 'APPROVE' | 'REJECT' }
  | { kind: 'link'; id: string; reversalId?: string };

export async function actOnPayment(context: Context, action: PaymentAction) {
  const request = { ...options, headers: await csrfHeaders() };
  const group = { groupId: context.id, settlementId: action.id };
  const direct = { friendId: context.id, settlementId: action.id };
  switch (action.kind) {
    case 'payment': {
      const body = { decision: action.decision };
      return requireData(context.kind === 'group' ? await api.decideGroupSettlement({ ...request, path: group, body })
        : await api.decideDirectSettlement({ ...request, path: direct, body }));
    }
    case 'request': {
      const headers = { ...request.headers, 'Idempotency-Key': action.key };
      return requireData(context.kind === 'group' ? await api.requestGroupReversal({ ...request, path: group, headers })
        : await api.requestDirectReversal({ ...request, path: direct, headers }));
    }
    case 'reversal': {
      const body = { decision: action.decision };
      return requireData(context.kind === 'group'
        ? await api.decideGroupReversal({ ...request, path: { ...group, reversalId: action.reversalId }, body })
        : await api.decideDirectReversal({ ...request, path: { ...direct, reversalId: action.reversalId }, body }));
    }
    case 'link':
      return requireData(action.reversalId
        ? await api.issueReversalGuestLink({ ...request, path: { ...group, reversalId: action.reversalId } })
        : await api.issueSettlementGuestLink({ ...request, path: group }));
  }
}

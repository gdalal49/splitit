import { useContext, useEffect, useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { decideGuestSettlement, previewGuestSettlement } from '../../shared/api/generated/sdk.gen';
import { ApiError, options, requireData, requireNoContent } from '../../shared/api/session';
import { actionClass } from '../collaboration/workspace';
import { asDecimal } from '../expenses/expense-preview';
import { Skeleton } from '../../app/Skeleton';
import { TabRecoveryContext } from '../../app/tab-recovery';

export function GuestSettlement() {
  const recovery = useContext(TabRecoveryContext);
  const [token] = useState(() => {
    if (!location.hash) return recovery?.getPayment() ?? '';
    const candidate = new URLSearchParams(location.hash.slice(1)).get('token');
    return candidate && /^[A-Za-z0-9_-]{43}$/.test(candidate) ? candidate : '';
  });
  useEffect(() => {
    recovery?.setPayment(token || null);
    if (location.hash) window.history.replaceState(window.history.state, '', location.pathname + location.search);
  }, [recovery, token]);
  const preview = useQuery({ queryKey: ['guest-settlement'], enabled: !!token, retry: false, gcTime: 0,
    queryFn: async ({ signal }) => requireData(await previewGuestSettlement({ ...options, signal, body: { token } })),
  });
  const decide = useMutation({
    mutationFn: async (accept: boolean) => {
      requireNoContent(await decideGuestSettlement({ ...options, body: { accept, token } }));
    },
    onSuccess: () => recovery?.setPayment(null),
  });
  const unavailable = preview.error instanceof ApiError && [400, 403, 404, 409, 410].includes(preview.error.status);

  return <section className="workspace-panel standalone-card surface-stack" aria-labelledby="guest-title">
    <h2 id="guest-title" className="section-title">Guest payment decision</h2>
    {!token || unavailable ? <p role="alert">This link is unavailable.</p>
      : preview.isError ? <>
        <p role="alert">Could not check this link. Try again when your connection is available.</p>
        <button className={actionClass} type="button" onClick={() => void preview.refetch()}>Try again</button>
      </> : preview.isPending ? <Skeleton label="Checking link…" lines={3} />
      : <>
        <p className="status-note">{preview.data.payerName} paid {preview.data.currency} {asDecimal(preview.data.amountMinor, preview.data.minorUnits)}.</p>
        {preview.data.reversal && <p>This request reverses the full recorded payment.</p>}
        {decide.isSuccess ? <p role="status">{decide.variables ? 'Your confirmation was recorded.' : 'Your rejection was recorded.'}</p>
          : <div className="workspace-action-row">
            <button className={`${actionClass} primary-action`} type="button" disabled={decide.isPending} onClick={() => decide.mutate(true)}>
              {preview.data.reversal ? 'Approve reversal' : 'Confirm receipt'}
            </button>
            <button className={actionClass} type="button" disabled={decide.isPending} onClick={() => decide.mutate(false)}>Reject</button>
          </div>}
        {decide.isError && <p role="alert">{decide.error.message}</p>}
      </>}
  </section>;
}

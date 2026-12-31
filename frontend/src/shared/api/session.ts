import { getCsrfToken } from './generated/sdk.gen';
import type { Problem } from './generated/types.gen';

export const sessionExpiredEvent = 'expense-sharing:session-expired';

export const options = { credentials: 'same-origin', cache: 'no-store' } as const;

export class ApiError extends Error {
  readonly type?: string;

  constructor(public readonly status: number, problem?: Problem) {
    super(problem?.detail ?? 'The request failed. Try again.');
    this.type = problem?.type;
    if (status === 401) window.dispatchEvent(new Event(sessionExpiredEvent));
  }
}

type Result<T> = { data?: T; response?: Response; error?: Problem };

export function requireData<T>(result: Result<T>): T {
  if (result.data === undefined) {
    throw new ApiError(result.response?.status ?? 0, result.error);
  }
  return result.data;
}

export function requireNoContent(result: Result<unknown>) {
  if (result.response?.status !== 204) {
    throw new ApiError(result.response?.status ?? 0, result.error);
  }
}

let csrfRequest: Promise<{ 'X-CSRF-TOKEN': string }> | undefined;

export function csrfHeaders() {
  csrfRequest ??= getCsrfToken(options).then((result) => ({ 'X-CSRF-TOKEN': requireData(result).token }))
    .finally(() => { csrfRequest = undefined; });
  return csrfRequest;
}

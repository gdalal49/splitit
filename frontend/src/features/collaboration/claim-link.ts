const stashKey = 'pending-guest-claim';

function validToken(token: string | null) {
  return token && /^[A-Za-z0-9_-]{43}$/.test(token) ? token : null;
}

function tokenFromLink() {
  return location.pathname === '/invitations'
    ? validToken(new URLSearchParams(location.hash.slice(1)).get('claim'))
    : null;
}

export function rememberClaimForSignIn() {
  const token = tokenFromLink();
  if (token) sessionStorage.setItem(stashKey, token);
}

export function pendingClaimFromBrowser() {
  return tokenFromLink() ?? validToken(sessionStorage.getItem(stashKey));
}

export function clearClaimHandoff() {
  sessionStorage.removeItem(stashKey);
}

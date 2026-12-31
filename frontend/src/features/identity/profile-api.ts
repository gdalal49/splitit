import {
  confirmEmailVerification as confirmEmailVerificationApi,
  confirmPasswordReset as confirmPasswordResetApi,
  getAuthMethods,
  getProfile,
  loginWithPassword,
  registerWithPassword,
  requestEmailVerification as requestEmailVerificationApi,
  requestPasswordReset as requestPasswordResetApi,
  setOrChangePassword as setOrChangePasswordApi,
  signOutCurrentSession,
  startGoogleLink as startGoogleLinkApi,
  updateProfile,
} from '../../shared/api/generated/sdk.gen';
import type {
  AuthMethods,
  LoginRequest,
  Profile,
  ProfileUpdate,
  RegisterRequest,
  SetPasswordRequest,
} from '../../shared/api/generated/types.gen';
import { csrfHeaders, options, requireData, requireNoContent } from '../../shared/api/session';

export async function loadProfile(signal: AbortSignal) {
  const result = await getProfile({ ...options, signal });
  if (result.response?.status === 401) return null;
  return requireData(result);
}

export async function registerAccount(body: RegisterRequest): Promise<Profile> {
  const result = await registerWithPassword({ ...options, body, headers: await csrfHeaders() });
  if (result.data === undefined) {
    throw new Error(result.error?.detail ?? 'Could not create your account. Try again.');
  }
  return result.data;
}

export async function signInWithPassword(body: LoginRequest): Promise<Profile> {
  const result = await loginWithPassword({ ...options, body, headers: await csrfHeaders() });
  if (result.data === undefined) {
    throw new Error(result.error?.detail ?? 'Invalid email or password.');
  }
  return result.data;
}

export async function saveProfile(body: ProfileUpdate) {
  return requireData(await updateProfile({ ...options, body, headers: await csrfHeaders() }));
}

export async function signOut() {
  requireNoContent(await signOutCurrentSession({ ...options, headers: await csrfHeaders() }));
}

export async function loadAuthMethods(signal?: AbortSignal): Promise<AuthMethods> {
  return requireData(await getAuthMethods({ ...options, signal }));
}

export async function requestEmailVerification() {
  requireNoContent(await requestEmailVerificationApi({ ...options, headers: await csrfHeaders() }));
}

export async function confirmEmailVerification(token: string) {
  const result = await confirmEmailVerificationApi({ ...options, body: { token }, headers: await csrfHeaders() });
  if (result.error) {
    throw new Error(result.error.detail ?? 'This link is invalid or has expired. Request a new one.');
  }
  requireNoContent(result);
}

export async function requestPasswordReset(email: string) {
  requireNoContent(await requestPasswordResetApi({ ...options, body: { email }, headers: await csrfHeaders() }));
}

export async function confirmPasswordReset(token: string, password: string) {
  const result = await confirmPasswordResetApi({ ...options, body: { token, password }, headers: await csrfHeaders() });
  if (result.error) {
    throw new Error(result.error.detail ?? 'This link is invalid or has expired. Request a new one.');
  }
  requireNoContent(result);
}

export async function setOrChangePassword(body: SetPasswordRequest): Promise<AuthMethods> {
  const result = await setOrChangePasswordApi({ ...options, body, headers: await csrfHeaders() });
  if (result.data === undefined) {
    throw new Error(result.error?.detail ?? 'Could not update your password. Try again.');
  }
  return result.data;
}

export async function startGoogleLink(): Promise<string> {
  const data = requireData(await startGoogleLinkApi({ ...options, headers: await csrfHeaders() }));
  return data.authorizationUrl;
}

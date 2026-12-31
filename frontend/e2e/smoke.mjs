import assert from 'node:assert/strict';
import { chromium, request } from 'playwright';

const baseUrl = process.env.E2E_BASE_URL ?? 'http://localhost:5173';

const api = await request.newContext({ baseURL: baseUrl });
const meRes = await api.get('/api/v1/me');
assert.equal(meRes.status(), 401, 'Unauthenticated /api/v1/me must return 401');
await api.dispose();

const browser = await chromium.launch();
try {
  const page = await browser.newPage();
  await page.goto(baseUrl);
  await page.getByRole('heading', { name: 'Shared expenses, settled with clarity.' }).waitFor();
  await page.getByRole('button', { name: 'Sign in' }).first().click();
  await page.getByRole('dialog').waitFor();
  await page.getByRole('link', { name: 'Sign in with Google' }).waitFor();
  await page.getByRole('button', { name: 'Forgot password?' }).waitFor();

  // Verify fragment token is stripped immediately on /verify-email
  await page.goto(`${baseUrl}/verify-email#token=${'a'.repeat(43)}`);
  await page.getByRole('heading', { name: 'Confirm your email' }).waitFor();
  assert.equal(new URL(page.url()).hash, '', 'Verification token hash must be stripped from URL');
  console.log('Smoke checks passed against', baseUrl);
} finally {
  await browser.close();
}

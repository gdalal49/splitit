import axe from 'axe-core';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import type { ExpenseDetails } from '../../shared/api/generated/types.gen';
import { ApiError } from '../../shared/api/session';
import { ExpenseForm } from './ExpenseForm';
import { asDecimal, minorUnits, previewExpense } from './expense-preview';

const people = [{ id: 'a', displayName: 'Asha' }, { id: 'b', displayName: 'Ben' }, { id: 'c', displayName: 'Cora' }];
const categories = [{ code: 'GENERAL', label: 'General' }];
const currencies = [{ code: 'INR', minorUnits: 2 }];
const saved: ExpenseDetails = {
  expense: { id: 'expense', version: 7, description: 'Dinner', date: '2026-02-03', categoryCode: 'GENERAL',
    amountMinor: '101', currency: 'INR', baseAmountMinor: '101', baseCurrency: 'INR', canEdit: true, financiallyLocked: false },
  notes: 'Shared note', strategy: 'EQUAL',
  payers: [{ participantId: 'a', amountMinor: '101', baseAmountMinor: '101', percentage: null }],
  participants: [{ participantId: 'b', amountMinor: '101', baseAmountMinor: '101', percentage: null }],
};

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

test('previews exact minor units and breaks tied remainders in participant order', () => {
  expect(minorUnits('5.125', 3)).toBe(5125n);
  expect(minorUnits('5.1', 0)).toBeNull();
  expect(minorUnits('92233720368547758.07', 2)).toBe(9223372036854775807n);
  expect(minorUnits('92233720368547758.08', 2)).toBeNull();
  expect(asDecimal('-1', 2)).toBe('-0.01');
  expect(previewExpense({ amount: '1.01', strategy: 'PERCENTAGE', payers: { c: '1.01' },
    participants: { b: '87.5', a: '12.5' } }, 2)).toMatchObject({
    ok: true, shares: [{ participantId: 'a', minor: '13' }, { participantId: 'b', minor: '88' }],
  });
  expect(previewExpense({ amount: '0.01', strategy: 'EQUAL', payers: { c: '0.01' }, participants: { b: '', a: '' } }, 2))
    .toMatchObject({ ok: true, shares: [{ participantId: 'a', minor: '1' }, { participantId: 'b', minor: '0' }] });
});

test('submits separate payers and participants and reuses the same request key on retry', async () => {
  const submit = vi.fn().mockRejectedValueOnce(new Error('Network connection lost')).mockResolvedValueOnce(saved);
  render(<QueryClientProvider client={new QueryClient()}><ExpenseForm accountId="account" people={people}
    categories={categories} currencies={currencies} baseCurrency="INR" submitExpense={submit}
    onSaved={vi.fn()} onReload={vi.fn()} /></QueryClientProvider>);
  fireEvent.change(screen.getByLabelText('Description'), { target: { value: 'Dinner' } });
  fireEvent.change(screen.getByLabelText('Expense amount (INR)'), { target: { value: '10.01' } });
  fireEvent.click(screen.getByRole('button', { name: 'Multiple people paid' }));
  fireEvent.click(screen.getByLabelText('Asha paid'));
  fireEvent.click(screen.getByLabelText('Cora paid'));
  fireEvent.change(screen.getByLabelText('Amount paid by Asha'), { target: { value: '6.00' } });
  fireEvent.change(screen.getByLabelText('Amount paid by Cora'), { target: { value: '4.01' } });
  fireEvent.click(screen.getByRole('button', { name: 'Choose people' }));
  fireEvent.click(screen.getByLabelText('Split with Ben'));
  fireEvent.click(screen.getByLabelText('Split with Asha'));
  const preview = within(screen.getByRole('region', { name: 'Split preview' }));
  expect(preview.getByText('INR 5.01')).toBeTruthy();
  expect(preview.getByText('INR 5.00')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: 'Save expense' }));
  expect((await screen.findByRole('alert')).textContent).toBe('Network connection lost');
  fireEvent.click(screen.getByRole('button', { name: 'Save expense' }));
  await waitFor(() => expect(submit).toHaveBeenCalledTimes(2));
  expect(submit.mock.calls[0]).toEqual(submit.mock.calls[1]);
  expect(submit.mock.calls[0]?.[0]).toMatchObject({ amountMinor: '1001', payers: [
    { participantId: 'a', amountMinor: '600' }, { participantId: 'c', amountMinor: '401' },
  ], participants: [{ participantId: 'a' }, { participantId: 'b' }] });
});

test('keeps a stale edit draft until the user chooses to discard and reload', async () => {
  const submit = vi.fn().mockRejectedValue(new ApiError(409, { type: 'urn:expense-sharing:problem:stale-expense',
    title: 'Conflict', status: 409, detail: 'This expense changed.' }));
  const reload = vi.fn();
  render(<QueryClientProvider client={new QueryClient()}><ExpenseForm accountId="account" people={people}
    categories={categories} currencies={currencies} baseCurrency="INR" initial={saved} submitExpense={submit}
    onSaved={vi.fn()} onReload={reload} /></QueryClientProvider>);
  const description = screen.getByLabelText('Description') as HTMLInputElement;
  fireEvent.change(description, { target: { value: 'My draft' } });
  fireEvent.click(screen.getByRole('button', { name: 'Save expense' }));
  await screen.findByText('This expense changed.');
  expect(description.value).toBe('My draft');
  expect(submit.mock.calls[0]?.[3]).toBe(7);
  expect(reload).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button', { name: 'Discard draft and reload expense' }));
  expect(reload).toHaveBeenCalledOnce();
});

test('retains the booked conversion for metadata edits and requires review for a changed date', async () => {
  const converted: ExpenseDetails = {
    ...saved, expense: { ...saved.expense, currency: 'USD', baseAmountMinor: '8686' },
    conversion: {
      id: 'booked-quote', originalCurrency: 'USD', baseCurrency: 'INR', originalAmountMinor: '101',
      baseAmountMinor: '8686', method: 'CUSTOM', rate: '86', rateDate: null, provider: null,
      cached: false, expiresAt: '2026-02-03T10:15:00Z',
    },
  };
  const submit = vi.fn().mockResolvedValue(converted);
  render(<QueryClientProvider client={new QueryClient()}><ExpenseForm accountId="account" groupId="group" people={people}
    categories={categories} currencies={[...currencies, { code: 'USD', minorUnits: 2 }]} baseCurrency="INR"
    initial={converted} submitExpense={submit} onSaved={vi.fn()} onReload={vi.fn()} /></QueryClientProvider>);
  const save = screen.getByRole<HTMLButtonElement>('button', { name: 'Save expense' });
  fireEvent.change(screen.getByLabelText('Expense date'), { target: { value: '2026-02-04' } });
  expect(save.disabled).toBe(true);
  fireEvent.change(screen.getByLabelText('Expense date'), { target: { value: saved.expense.date } });
  fireEvent.change(screen.getByLabelText('Notes'), { target: { value: 'Updated metadata' } });
  fireEvent.click(save);
  await waitFor(() => expect(submit).toHaveBeenCalledOnce());
  expect(submit.mock.calls[0]?.[0]).toMatchObject({ originalCurrency: 'USD', exchangeQuoteId: 'booked-quote', notes: 'Updated metadata' });
});

test('requires a current FX quote before saving a newly reviewed conversion', async () => {
  const submit = vi.fn().mockResolvedValue(saved);
  let quoteNumber = 0;
  vi.stubGlobal('fetch', vi.fn((resource: RequestInfo | URL) => {
    const { pathname } = new URL(new Request(resource).url);
    if (pathname === '/api/v1/session/csrf') return Promise.resolve(Response.json({ token: 'fixture-csrf' }));
    if (pathname !== '/api/v1/groups/group/exchange-quotes') return Promise.reject(new Error('Unexpected request'));
    quoteNumber++;
    return Promise.resolve(Response.json({
      id: `quote-${quoteNumber}`, originalCurrency: 'INR', baseCurrency: 'USD', originalAmountMinor: '101',
      baseAmountMinor: '1', method: 'AUTOMATIC', rate: '0.01', cached: false,
      expiresAt: new Date(Date.now() + (quoteNumber === 1 ? -1000 : 60_000)).toISOString(),
    }));
  }));
  render(<QueryClientProvider client={new QueryClient()}><ExpenseForm accountId="account" groupId="group" people={people}
    categories={categories} currencies={[...currencies, { code: 'USD', minorUnits: 2 }]} baseCurrency="USD"
    initial={saved} submitExpense={submit} onSaved={vi.fn()} onReload={vi.fn()} /></QueryClientProvider>);
  fireEvent.click(screen.getByRole('button', { name: 'Review conversion' }));
  await screen.findByText(/This conversion quote expired/);
  const save = screen.getByRole<HTMLButtonElement>('button', { name: 'Save expense' });
  expect(save.disabled).toBe(true);
  expect(submit).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button', { name: 'Review new conversion' }));
  await waitFor(() => expect(save.disabled).toBe(false));
  fireEvent.click(save);
  await waitFor(() => expect(submit).toHaveBeenCalledOnce());
  expect(submit.mock.calls[0]?.[0]).toMatchObject({ exchangeQuoteId: 'quote-2' });
});

test('announces and focuses a split total error without saving an invalid draft', async () => {
  const submit = vi.fn();
  const { container } = render(<QueryClientProvider client={new QueryClient()}><ExpenseForm accountId="account"
    people={people} categories={categories} currencies={currencies} baseCurrency="INR" initial={saved}
    submitExpense={submit} onSaved={vi.fn()} onReload={vi.fn()} /></QueryClientProvider>);
  fireEvent.click(screen.getByText('Payers', { selector: 'summary' }));
  fireEvent.change(screen.getByLabelText('Amount paid by Asha'), { target: { value: '0.50' } });
  fireEvent.click(screen.getByRole('button', { name: 'Save expense' }));
  const alert = await screen.findByRole('alert');
  expect(alert.textContent).toBe('Payer amounts must equal the expense amount.');
  expect(document.activeElement).toBe(alert);
  expect(submit).not.toHaveBeenCalled();
  const results = await axe.run(container, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa', 'wcag21aa'] } });
  expect(results.violations).toEqual([]);
});

import type { ExpenseDraft } from '../../shared/api/generated/types.gen';

const MAX_MINOR = 9223372036854775807n;
const FULL_PERCENT = 100_000_000n;

export function minorUnits(value: string, digits: number): bigint | null {
  const match = /^(\d+)(?:\.(\d+))?$/.exec(value.trim());
  if (!match || !match[1]) return null;
  const fractional = match[2] ?? '';
  if (fractional.length > digits) return null;
  const amount = BigInt(match[1] + fractional.padEnd(digits, '0'));
  return amount <= MAX_MINOR ? amount : null;
}

export function asDecimal(amountMinor: string, digits: number) {
  if (!digits) return amountMinor;
  const negative = amountMinor.startsWith('-');
  const magnitude = negative ? amountMinor.slice(1) : amountMinor;
  const padded = magnitude.padStart(digits + 1, '0');
  return `${negative ? '-' : ''}${padded.slice(0, -digits)}.${padded.slice(-digits)}`;
}

type PreviewInput = {
  amount: string;
  strategy: ExpenseDraft['strategy'];
  payers: Record<string, string>;
  participants: Record<string, string>;
};

type Preview = {
  ok: true;
  total: string;
  payers: ExpenseDraft['payers'];
  participants: ExpenseDraft['participants'];
  shares: { participantId: string; minor: string }[];
} | { ok: false; message: string };

function invalid(message: string): Preview {
  return { ok: false, message };
}

export function previewExpense(input: PreviewInput, digits: number): Preview {
  const total = minorUnits(input.amount, digits);
  if (total === null || total === 0n) return invalid('Enter a positive expense amount in the selected currency.');

  const payers: ExpenseDraft['payers'] = [];
  let paid = 0n;
  for (const [participantId, value] of Object.entries(input.payers)) {
    const minor = minorUnits(value, digits);
    if (minor === null || minor === 0n) return invalid('Enter a positive amount for each payer.');
    paid += minor;
    payers.push({ participantId, amountMinor: minor.toString() });
  }
  if (paid !== total) return invalid('Payer amounts must equal the expense amount.');

  const chosen = Object.keys(input.participants).sort();
  if (chosen.length === 0) return invalid('Choose at least one participant for the split.');

  const participants: ExpenseDraft['participants'] = [];
  const weights: bigint[] = [];
  for (const participantId of chosen) {
    const value = input.participants[participantId] ?? '';
    switch (input.strategy) {
      case 'EQUAL':
        weights.push(1n);
        participants.push({ participantId });
        break;
      case 'EXACT': {
        const share = minorUnits(value, digits);
        if (share === null) return invalid('Enter an amount for every selected participant.');
        weights.push(share);
        participants.push({ participantId, amountMinor: share.toString() });
        break;
      }
      case 'PERCENTAGE': {
        const weight = minorUnits(value, 6);
        if (weight === null || weight === 0n || weight > FULL_PERCENT) {
          return invalid('Enter each percentage above zero, using up to six decimal places.');
        }
        weights.push(weight);
        participants.push({ participantId, percentage: asDecimal(weight.toString(), 6) });
        break;
      }
    }
  }

  const weightSum = weights.reduce((sum, weight) => sum + weight, 0n);
  if (input.strategy === 'EXACT' && weightSum !== total) return invalid('Split amounts must equal the expense amount.');
  if (input.strategy === 'PERCENTAGE' && weightSum !== FULL_PERCENT) return invalid('Percentages must add up to 100%.');

  const quotas = chosen.map((participantId, index) => {
    const numerator = total * (weights[index] ?? 0n);
    return { participantId, minor: numerator / weightSum, remainder: numerator % weightSum };
  });
  let left = total - quotas.reduce((sum, row) => sum + row.minor, 0n);
  const ranked = [...quotas].sort((a, b) => a.remainder === b.remainder
    ? (a.participantId < b.participantId ? -1 : 1) : a.remainder > b.remainder ? -1 : 1);
  for (const row of ranked) {
    if (!left) break;
    row.minor++;
    left--;
  }
  return {
    ok: true, total: total.toString(), payers, participants,
    shares: quotas.map(({ participantId, minor }) => ({ participantId, minor: minor.toString() })),
  };
}

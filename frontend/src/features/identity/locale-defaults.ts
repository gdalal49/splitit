export type SelectOption = {
  value: string;
  label: string;
  searchText: string;
};

const TIME_ZONE_CURRENCY: Record<string, string> = {
  'Asia/Kolkata': 'INR',
  'Asia/Calcutta': 'INR',
  'Asia/Tokyo': 'JPY',
  'Asia/Seoul': 'KRW',
  'Asia/Singapore': 'SGD',
  'Asia/Hong_Kong': 'HKD',
  'Asia/Shanghai': 'CNY',
  'Asia/Taipei': 'TWD',
  'Asia/Dubai': 'AED',
  'Asia/Riyadh': 'SAR',
  'Asia/Bangkok': 'THB',
  'Asia/Jakarta': 'IDR',
  'Asia/Kuala_Lumpur': 'MYR',
  'Asia/Manila': 'PHP',
  'Asia/Ho_Chi_Minh': 'VND',
  'Asia/Saigon': 'VND',
  'Asia/Karachi': 'PKR',
  'Asia/Dhaka': 'BDT',
  'Asia/Colombo': 'LKR',
  'Asia/Kathmandu': 'NPR',
  'Asia/Jerusalem': 'ILS',
  'Europe/London': 'GBP',
  'Europe/Zurich': 'CHF',
  'Europe/Stockholm': 'SEK',
  'Europe/Oslo': 'NOK',
  'Europe/Copenhagen': 'DKK',
  'Europe/Warsaw': 'PLN',
  'Europe/Istanbul': 'TRY',
  'Europe/Moscow': 'RUB',
  'Europe/Kyiv': 'UAH',
  'Europe/Paris': 'EUR',
  'Europe/Berlin': 'EUR',
  'Europe/Madrid': 'EUR',
  'Europe/Rome': 'EUR',
  'Europe/Amsterdam': 'EUR',
  'Europe/Brussels': 'EUR',
  'Europe/Vienna': 'EUR',
  'Europe/Lisbon': 'EUR',
  'Europe/Dublin': 'EUR',
  'Europe/Helsinki': 'EUR',
  'Europe/Athens': 'EUR',
  'America/New_York': 'USD',
  'America/Chicago': 'USD',
  'America/Denver': 'USD',
  'America/Los_Angeles': 'USD',
  'America/Phoenix': 'USD',
  'America/Toronto': 'CAD',
  'America/Vancouver': 'CAD',
  'America/Sao_Paulo': 'BRL',
  'America/Mexico_City': 'MXN',
  'America/Argentina/Buenos_Aires': 'ARS',
  'America/Bogota': 'COP',
  'America/Lima': 'PEN',
  'America/Santiago': 'CLP',
  'Australia/Sydney': 'AUD',
  'Australia/Melbourne': 'AUD',
  'Australia/Brisbane': 'AUD',
  'Australia/Perth': 'AUD',
  'Pacific/Auckland': 'NZD',
  'Africa/Johannesburg': 'ZAR',
  'Africa/Cairo': 'EGP',
  'Africa/Lagos': 'NGN',
  'Africa/Nairobi': 'KES',
};

const REGION_CURRENCY: Record<string, string> = {
  IN: 'INR', US: 'USD', GB: 'GBP', CA: 'CAD', AU: 'AUD', NZ: 'NZD', SG: 'SGD',
  JP: 'JPY', KR: 'KRW', CN: 'CNY', HK: 'HKD', TW: 'TWD', AE: 'AED', SA: 'SAR',
  ZA: 'ZAR', BR: 'BRL', MX: 'MXN', CH: 'CHF', SE: 'SEK', NO: 'NOK', DK: 'DKK',
  PL: 'PLN', TR: 'TRY', ID: 'IDR', TH: 'THB', MY: 'MYR', PH: 'PHP', VN: 'VND',
  PK: 'PKR', BD: 'BDT', LK: 'LKR', NP: 'NPR', IL: 'ILS', EG: 'EGP', NG: 'NGN',
  KE: 'KES', RU: 'RUB', UA: 'UAH', AR: 'ARS', CL: 'CLP', CO: 'COP', PE: 'PEN',
  DE: 'EUR', FR: 'EUR', ES: 'EUR', IT: 'EUR', NL: 'EUR', BE: 'EUR', AT: 'EUR',
  PT: 'EUR', IE: 'EUR', FI: 'EUR', GR: 'EUR', LU: 'EUR', SK: 'EUR', SI: 'EUR',
  EE: 'EUR', LV: 'EUR', LT: 'EUR', CY: 'EUR', MT: 'EUR', HR: 'EUR',
};

export function currencyOptions(): SelectOption[] {
  const names = typeof Intl.DisplayNames === 'function'
    ? new Intl.DisplayNames(['en'], { type: 'currency' })
    : null;
  return Intl.supportedValuesOf('currency').map((code) => {
    const name = names?.of(code);
    const label = name && name !== code ? `${code} — ${name}` : code;
    return {
      value: code,
      label,
      searchText: `${code} ${name ?? ''}`.toLowerCase(),
    };
  });
}

const ZONE_ALIASES: Record<string, string> = {
  'Asia/Calcutta': 'Asia/Kolkata',
  'Asia/Saigon': 'Asia/Ho_Chi_Minh',
  'Europe/Kiev': 'Europe/Kyiv',
};

export function timeZoneOptions(): SelectOption[] {
  const seen = new Set<string>(['UTC', ...Object.values(ZONE_ALIASES)]);
  for (const zone of Intl.supportedValuesOf('timeZone')) {
    seen.add(zone);
  }
  return [...seen].sort().map((zone) => ({
    value: zone,
    label: zone.replaceAll('_', ' '),
    searchText: `${zone} ${zone.replaceAll('_', ' ')}`.toLowerCase(),
  }));
}

let cachedCurrencies: SelectOption[] | null = null;
let cachedTimeZones: SelectOption[] | null = null;

export function getCurrencyOptions(): SelectOption[] {
  cachedCurrencies ??= currencyOptions();
  return cachedCurrencies;
}

export function getTimeZoneOptions(): SelectOption[] {
  cachedTimeZones ??= timeZoneOptions();
  return cachedTimeZones;
}

export function detectDeviceDefaults(): { currency: string; timeZone: string } {
  const availableZones = new Set(getTimeZoneOptions().map((option) => option.value));
  const availableCurrencies = new Set(Intl.supportedValuesOf('currency'));

  let rawZone: string;
  try {
    rawZone = Intl.DateTimeFormat().resolvedOptions().timeZone ?? '';
  } catch {
    rawZone = '';
  }
  const canonicalZone = ZONE_ALIASES[rawZone] ?? rawZone;
  const timeZone = availableZones.has(canonicalZone) ? canonicalZone : 'UTC';

  // Prefer the device time zone's currency first (handles e.g. en-US browser in Asia/Kolkata).
  const fromZone = TIME_ZONE_CURRENCY[rawZone];
  if (fromZone && availableCurrencies.has(fromZone)) {
    return { currency: fromZone, timeZone };
  }

  const locale = (typeof navigator !== 'undefined' && (navigator.languages?.[0] ?? navigator.language)) || '';
  const region = locale.split('-')[1]?.toUpperCase();
  const fromRegion = region ? REGION_CURRENCY[region] : undefined;
  const currency = fromRegion && availableCurrencies.has(fromRegion) ? fromRegion : 'USD';
  return { currency, timeZone };
}

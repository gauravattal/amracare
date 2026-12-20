// DEV-043 (handbook 9aa): the offline counter's rules, without React or storage (tested in offline.test.ts).
// Bills made offline must print exactly what the server will record, so the GST and round-off rules here are the
// same as the server's BillMath (a line's taxable part = amount × 100 ÷ (100 + rate), half up; CGST gets the odd
// paisa; one round-off to the rupee, 50 paise and up rounding up).

/** Reference data (patients, charges, sessions) older than this is deleted from the device (EC-58). */
export const KEEP_MS = 72 * 3600_000;

/** "2627" for a date in the financial year 2026-27 (1 April to 31 March, India time). */
export function financialYear(at: Date): string {
  const ist = new Date(at.getTime() + 5.5 * 3600_000);
  const y = ist.getUTCFullYear(), m = ist.getUTCMonth() + 1;
  const start = m >= 4 ? y : y - 1;
  return `${String(start).slice(2)}${String(start + 1).slice(2)}`;
}

/** The device's next number: B07/2627/000001. */
export function documentNumber(prefix: string, fy: string, seq: number): string {
  return `${prefix}/${fy}/${String(seq).padStart(6, '0')}`;
}

export interface Line { amount: number; taxable: number; cgst: number; sgst: number; rate: number }

/** One line's split, in paise. */
export function line(amount: number, rate: number): Line {
  const taxable = rate === 0 ? amount : Number((BigInt(amount) * 10000n * 2n / BigInt(10000 + rate * 100) + 1n) / 2n);
  const tax = amount - taxable;
  const cgst = Math.floor((tax + 1) / 2);
  return { amount, taxable, cgst, sgst: tax - cgst, rate };
}

/** 49 paise down, 50 up. */
export function roundOff(total: number): number {
  const rem = total % 100;
  return rem >= 50 ? 100 - rem : -rem;
}

export function totals(lines: Line[]): { total: number; roundOff: number; payable: number; byRate: Line[] } {
  const total = lines.reduce((a, l) => a + l.amount, 0);
  const by = new Map<number, Line>();
  for (const l of lines) {
    const s = by.get(l.rate) ?? { amount: 0, taxable: 0, cgst: 0, sgst: 0, rate: l.rate };
    by.set(l.rate, { amount: s.amount + l.amount, taxable: s.taxable + l.taxable, cgst: s.cgst + l.cgst, sgst: s.sgst + l.sgst, rate: l.rate });
  }
  const ro = roundOff(total);
  return { total, roundOff: ro, payable: total + ro, byRate: [...by.values()].sort((a, b) => a.rate - b.rate) };
}

export const rupees = (paise: number): string => `${paise < 0 ? '-' : ''}${Math.floor(Math.abs(paise) / 100)}.${String(Math.abs(paise) % 100).padStart(2, '0')}`;

export function toPaise(s: string): number | null {
  const v = s.trim();
  if (!/^[0-9]{1,8}(\.[0-9]{1,2})?$/.test(v)) return null;
  const [r, p = ''] = v.split('.');
  return Number(r) * 100 + Number((p + '00').slice(0, 2));
}

export type Field = 'fullName' | 'sex' | 'phone' | 'locality' | 'preferredLanguage';
export const FIELDS: readonly Field[] = ['fullName', 'sex', 'phone', 'locality', 'preferredLanguage'];

/** EC-57: what the counter changed, field by field, with what it saw before. */
export function changes(before: Partial<Record<Field, string | undefined>>, after: Partial<Record<Field, string | undefined>>):
  Partial<Record<Field, { from: string; to: string }>> {
  const out: Partial<Record<Field, { from: string; to: string }>> = {};
  for (const f of FIELDS) {
    const a = (before[f] ?? '').trim(), b = (after[f] ?? '').trim();
    if (a !== b) out[f] = { from: a, to: b };
  }
  return out;
}

/** Kept reference data that is too old (EC-58). */
export const expired = (savedAt: number, now: number): boolean => now - savedAt > KEEP_MS;

/** Text for a WhatsApp copy of an offline bill (EC-59: when the printer is off). */
export function billMessage(hospital: string, number: string, patient: string, payable: number, cash: number, receipt: string | null): string {
  return [`${hospital}`, `Bill ${number} for ${patient}`, `Amount ₹${rupees(payable)}`, cash > 0 ? `Paid ₹${rupees(cash)} in cash${receipt ? ` (receipt ${receipt})` : ''}` : 'Not paid yet']
    .join('\n');
}

/** wa.me link for an Indian mobile number (10 digits, or with 91 / +91 in front). */
export function whatsappLink(phone: string | undefined, text: string): string {
  const d = (phone ?? '').replace(/\D/g, '');
  const to = d.length === 10 ? `91${d}` : d.length === 12 && d.startsWith('91') ? d : '';
  return `https://wa.me/${to}?text=${encodeURIComponent(text)}`;
}

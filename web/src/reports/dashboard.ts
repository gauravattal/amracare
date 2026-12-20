// DEV-044 (handbook 9ab): pure helpers for the owner dashboard. Money arrives as rupee text ("1234.50"); it is
// only turned into numbers for the chart's bar heights and the change against the previous period.

export type Preset = 'today' | 'yesterday' | '7' | '30' | 'month' | 'lastMonth' | 'custom';
export const PRESETS: readonly Exclude<Preset, 'custom'>[] = ['today', 'yesterday', '7', '30', 'month', 'lastMonth'];

const addDays = (iso: string, n: number): string => {
  const d = new Date(`${iso}T00:00:00Z`);
  d.setUTCDate(d.getUTCDate() + n);
  return d.toISOString().slice(0, 10);
};

/** Today in India, as YYYY-MM-DD. */
export const istToday = (now = Date.now()): string => new Date(now + 5.5 * 3600_000).toISOString().slice(0, 10);

/** The dates a preset covers, counted from today in India. */
export function range(p: Exclude<Preset, 'custom'>, today: string): { from: string; to: string } {
  switch (p) {
    case 'today': return { from: today, to: today };
    case 'yesterday': { const y = addDays(today, -1); return { from: y, to: y }; }
    case '7': return { from: addDays(today, -6), to: today };
    case '30': return { from: addDays(today, -29), to: today };
    case 'month': return { from: `${today.slice(0, 8)}01`, to: today };
    case 'lastMonth': { const end = addDays(`${today.slice(0, 8)}01`, -1); return { from: `${end.slice(0, 8)}01`, to: end }; }
  }
}

/** Rupee text to paise, exactly (no floating point). */
export function paise(rupees: string): bigint {
  const m = /^(-?)(\d+)(?:\.(\d{1,2}))?$/.exec(rupees.trim());
  if (!m) return 0n;
  const v = BigInt(m[2]) * 100n + BigInt((m[3] ?? '0').padEnd(2, '0'));
  return m[1] ? -v : v;
}

/** "₹1,12,770.50" with Indian grouping; whole rupees drop the paise ("₹1,12,770"). */
export function inr(rupees: string, keepPaise = false): string {
  const p = paise(rupees), neg = p < 0n, a = neg ? -p : p;
  const whole = (a / 100n).toString(), fraction = (a % 100n).toString().padStart(2, '0');
  const head = whole.slice(0, -3), tail = whole.slice(-3);
  const grouped = head ? `${head.replace(/\B(?=(\d{2})+(?!\d))/g, ',')},${tail}` : tail;
  return `${neg ? '−' : ''}₹${grouped}${keepPaise || fraction !== '00' ? `.${fraction}` : ''}`;
}

/** Whole-percent change from the previous period; null when there is nothing to compare with. */
export function change(now: string | number, before: string | number): number | null {
  const n = typeof now === 'number' ? BigInt(now) * 100n : paise(now);
  const b = typeof before === 'number' ? BigInt(before) * 100n : paise(before);
  if (b === 0n) return null;
  return Math.round((Number(n - b) / Number(b < 0n ? -b : b)) * 100);
}

/** Whole minutes since the summary was refreshed (0 for under a minute); null if never. */
export function minutesAgo(at: string | null | undefined, now = Date.now()): number | null {
  if (!at) return null;
  return Math.max(0, Math.floor((now - Date.parse(at)) / 60_000));
}

/** Bar heights as a share (0..1) of the largest value; all zero when nothing happened. */
export function shares(values: readonly bigint[]): number[] {
  const max = values.reduce((m, v) => (v > m ? v : m), 0n);
  return values.map((v) => (max === 0n || v <= 0n ? 0 : Number((v * 1000n) / max) / 1000));
}

/** "14 Dec" for a date label. */
export function shortDate(iso: string, lang: 'en' | 'mr' | 'hi'): string {
  const locale = lang === 'en' ? 'en-IN' : lang === 'mr' ? 'mr-IN' : 'hi-IN';
  return new Date(`${iso}T00:00:00Z`).toLocaleDateString(locale, { day: 'numeric', month: 'short', timeZone: 'UTC' });
}

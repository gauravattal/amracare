// DEV-054 rules for the bedside consumables panel (handbook 9an): one scan is one group of charge lines (one per batch),
// shown as one row; a scan can be undone within a day; refusals become the server's sentence or a translated one.
import { ApiProblem } from '../api/client';
import type { IpdChargeLine, Location } from '../api/generated/amracare';
import { t, type Lang } from '../i18n';

export type Scan = {
  groupId: string; description: string; units: number; amount: string; at: string; by: string;
  batches: string[]; undo: boolean; reversal: boolean; reason?: string; undone: boolean;
};

const paise = (s: string) => Math.round(Number(s) * 100);
const rupees = (p: number) => (p / 100).toFixed(2);

/** The lines of each scan or undo together, newest first. */
export function scans(lines: readonly IpdChargeLine[]): Scan[] {
  const by = new Map<string, Scan>();
  for (const l of lines) {
    const s = by.get(l.groupId) ?? { groupId: l.groupId, description: l.description, units: 0, amount: '0.00', at: l.chargedAt, by: l.chargedBy,
      batches: [], undo: true, reversal: !!l.reverses, reason: l.reason, undone: false };
    s.units += l.qtyUnits ?? 0;
    s.amount = rupees(paise(s.amount) + paise(l.amount));
    if (l.batchNo && !s.batches.includes(l.batchNo)) s.batches.push(l.batchNo);
    s.undo = s.undo && !!l.canUndo;
    s.undone = s.undone || !!l.reversed;
    by.set(l.groupId, s);
  }
  return [...by.values()].sort((a, b) => b.at.localeCompare(a.at));
}

/** Ward sub-stores first, then the others, active only. */
export function bedsideLocations(all: readonly Location[]): Location[] {
  const order = { WARD: 0, DISPENSARY: 1, STORE: 2 } as Record<string, number>;
  return all.filter((l) => l.active && l.kind in order).sort((a, b) => order[a.kind] - order[b.kind] || a.name.localeCompare(b.name));
}

const CODES: Record<string, Parameters<typeof t>[0]> = {
  'barcode-unknown': 'cuErrBarcode', 'consumable-only': 'cuErrMedicine', 'consumable-pick': 'cuErrPick', 'stock-item-inactive': 'cuErrInactive',
  'location-counting': 'cuErrCounting', 'location-quarantine': 'cuErrCounting', 'admission-closed': 'ipErrClosed', 'undo-too-late': 'cuErrLate',
  'charge-undone': 'cuErrUndone', 'charge-not-found': 'cuErrUndone',
};

export function consumableProblem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    if (e.status === 403) return t('errForbidden', lang);
    if (e.code === 'stock-insufficient') return lang === 'en' && e.problem.detail ? e.problem.detail : t('cuErrShort', lang);
    if (e.code === 'barcode-unknown' && lang === 'en' && e.problem.detail) return e.problem.detail;
    const k = CODES[e.code];
    if (k) return t(k, lang);
    if (e.status === 400) return t('cuErrInput', lang);
  }
  return t('errGeneric', lang);
}

/** The consumable lines' total, undos included. */
export const consumablesTotal = (lines: readonly IpdChargeLine[]): string =>
  rupees(lines.filter((l) => l.kind === 'CONSUMABLE').reduce((n, l) => n + paise(l.amount), 0));

/** DEV-056: the bed days charged now, one per day (a day posted again after a move shows its latest line). */
export const bedDays = (lines: readonly IpdChargeLine[]): IpdChargeLine[] =>
  lines.filter((l) => l.kind === 'BED' && !l.reverses && !l.reversed).sort((a, b) => (a.bedDay ?? 0) - (b.bedDay ?? 0));

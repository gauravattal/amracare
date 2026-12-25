// DEV-055 rules for ward store par levels and indents (handbook 9ao).
import { ApiProblem } from '../api/client';
import type { IndentLine, Location } from '../api/generated/amracare';
import { t, type Key, type Lang } from '../i18n';

/** What the store gives by default: what was asked, or what it has if that is less. */
export const defaultGive = (l: Pick<IndentLine, 'requestedUnits' | 'availableAtSupply'>): number =>
  Math.max(0, Math.min(l.requestedUnits ?? 0, l.availableAtSupply ?? 0));

export const wardStores = (all: readonly Location[]) => all.filter((l) => l.active && l.kind === 'WARD').sort((a, b) => a.name.localeCompare(b.name));
export const supplyStores = (all: readonly Location[]) => all.filter((l) => l.active && (l.kind === 'STORE' || l.kind === 'DISPENSARY')).sort((a, b) => a.name.localeCompare(b.name));

/** The par form: whole numbers, the par above the minimum. */
export function parError(min: string, par: string): Key | null {
  const a = Number(min), b = Number(par);
  if (!/^\d+$/.test(min.trim()) || !/^\d+$/.test(par.trim())) return 'inErrNumbers';
  if (b <= a) return 'inErrParMin';
  return null;
}

const CODES: Record<string, Key> = {
  'par-not-ward': 'inErrNotWard', 'par-below-min': 'inErrParMin', 'supply-needed': 'inErrSupply', 'same-location': 'errSameLocation',
  'issue-too-many': 'inErrTooMany', 'indent-nothing': 'inErrNothing', 'indent-not-open': 'inErrClosed', 'par-changed': 'errDrugChanged',
  'stock-item-inactive': 'cuErrInactive', 'not-whole-packs': 'stNotWhole', 'location-counting': 'cuErrCounting',
};

export function indentProblem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    if (e.status === 403) return t('errForbidden', lang);
    if (e.code === 'stock-insufficient') return lang === 'en' && e.problem.detail ? e.problem.detail : t('errStockShort', lang);
    const k = CODES[e.code];
    if (k) return t(k, lang);
    if (e.status === 400) return t('inErrNumbers', lang);
  }
  return t('errGeneric', lang);
}

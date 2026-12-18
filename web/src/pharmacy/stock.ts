// DEV-034 the pharmacy's item master on the web: unit words, how a conversion reads, form checks and error words.
// No React (tested in stock.test.ts). The server does the conversion and pricing (PackMath).
import { ApiProblem } from '../api/client';
import type { Balance, Conversion, StockItem } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';

export type BaseUnit = StockItem['baseUnit'];
export const BASE_UNITS: readonly BaseUnit[] = ['TABLET', 'CAPSULE', 'BOTTLE', 'VIAL', 'AMPOULE', 'TUBE', 'SACHET', 'INHALER', 'PIECE', 'PAIR', 'ML'];
const UNIT: Record<BaseUnit, Key> = { TABLET: 'buTablet', CAPSULE: 'buCapsule', BOTTLE: 'buBottle', VIAL: 'buVial', AMPOULE: 'buAmpoule',
  TUBE: 'buTube', SACHET: 'buSachet', INHALER: 'buInhaler', PIECE: 'buPiece', PAIR: 'buPair', ML: 'buMl' };
export const baseUnitText = (u: BaseUnit, lang: Lang): string => t(UNIT[u], lang);

/** "1 Box + 4 Strip + 6 tablet(s)" */
export function partsText(c: Conversion, unit: BaseUnit, lang: Lang): string {
  return c.parts.map((p) => `${p.count} ${p.pack ?? baseUnitText(unit, lang)}`).join(' + ');
}

/** "= 146 tablet(s) = 1 Box + 4 Strip + 6 tablet(s) · ₹92.95" */
export function conversionText(c: Conversion, unit: BaseUnit, lang: Lang): string {
  let s = `= ${c.units} ${baseUnitText(unit, lang)} = ${partsText(c, unit, lang)}`;
  if (c.price != null) s += ` · ₹${c.price}`;
  return s;
}

/** "Strip of 10, Box of 100" */
export const packsText = (item: Pick<StockItem, 'packs' | 'baseUnit'>, lang: Lang): string =>
  item.packs.filter((p) => p.active).map((p) => fill(t('stPackOf', lang), { name: p.name, n: p.units, unit: baseUnitText(item.baseUnit, lang) })).join(', ');

/** A rupee amount as typed ("35", "35.5", "35.50"), or null when it is not one. */
export const mrpOk = (s: string): boolean => /^[0-9]{1,7}(\.[0-9]{1,2})?$/.test(s.trim());

const CODES: Record<string, Key> = {
  'batch-exists': 'errBatchExists', 'batch-expired': 'errBatchExpired', 'pack-exists': 'errPackExists', 'last-pack': 'errLastPack',
  'base-unit-fixed': 'errBaseUnitFixed', 'stock-item-exists': 'errStockItemExists', 'stock-item-changed': 'errDrugChanged',
  'location-exists': 'errLocationExists', 'location-changed': 'errDrugChanged', 'barcode-exists': 'errPackExists', 'pack-required': 'errPackRequired',
  'bad-quantity': 'errRxInput',
  'stock-insufficient': 'errStockShort', 'not-whole-packs': 'stNotWhole', 'no-change': 'errNoChange', 'same-location': 'errSameLocation',
  'location-inactive': 'errLocationOff', 'location-other-branch': 'errLocationOff',
};
export function stockProblem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    if (e.status === 403) return t('errForbidden', lang);
    const k = CODES[e.code];
    if (k) return t(k, lang);
    if (e.status === 400) return t('errRxInput', lang);
  }
  return t('errGeneric', lang);
}

// DEV-036 balances and changes of stock (handbook 9r)

/** "2 Strip + 3 capsule(s)", or "0 capsule(s)" for an empty balance. */
export function balanceText(b: Pick<Balance, 'qty' | 'parts' | 'baseUnit'>, lang: Lang): string {
  if (b.qty === 0 || b.parts.length === 0) return `0 ${baseUnitText(b.baseUnit, lang)}`;
  return partsText({ units: b.qty, parts: b.parts, whole: true }, b.baseUnit, lang);
}

export type StockAction = 'issue' | 'adjust' | 'transfer' | 'writeoff';

/** Checks a change before it is sent: a whole number of units, a reason for corrections, two places for a move. */
export function changeError(a: StockAction, qty: string, reason: string, to: string, from: string): Key | null {
  const n = Number(qty.trim());
  if (!/^-?\d+$/.test(qty.trim()) || n === 0) return 'errRxInput';
  if (a !== 'adjust' && n < 0) return 'errRxInput';
  if ((a === 'adjust' || a === 'writeoff') && !reason.trim()) return 'errReasonNeeded';
  if (a === 'transfer' && (!to || to === from)) return 'errSameLocation';
  return null;
}

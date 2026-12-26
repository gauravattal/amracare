// DEV-040 billing on the web: what a line will cost before it is added (the server's figures are the ones saved),
// how money reads, and error words. No React (tested in billing.test.ts).
import { ApiProblem } from '../api/client';
import type { ChargeItemTaxCategory as TaxCategory } from '../api/generated/amracare';
import { t, type Key, type Lang } from '../i18n';
import { paise, rupeesText } from '../pharmacy/purchases';

export const TAX_CATEGORIES: readonly TaxCategory[] = ['EXEMPT', 'GST_5', 'GST_12', 'GST_18'];
export const taxRate = (c: TaxCategory): number => (c === 'EXEMPT' ? 0 : Number(c.slice(4)));

/** qty × price − discount in rupees, or null when the discount is bigger than the line or a value is not money. */
export function lineTotal(qty: number, price: string, discount: string): string | null {
  const p = paise(price), d = discount.trim() === '' ? 0n : paise(discount);
  if (p === null || d === null || !Number.isInteger(qty) || qty < 1) return null;
  const gross = p * BigInt(qty);
  return d > gross ? null : rupeesText(gross - d);
}

/** "₹699.00" */
export const inr = (rupees: string): string => `₹${rupees}`;

const CODES: Record<string, Key> = {
  'bill-changed': 'blErrChanged', 'bill-not-draft': 'blErrNotDraft', 'bill-empty': 'blErrEmpty', 'discount-too-big': 'blErrDiscount',
  'already-billed': 'blErrBilled', 'charge-exists': 'blErrChargeExists', 'charge-inactive': 'blErrChargeOff', 'charge-code-fixed': 'blErrCodeFixed',
  'bill-not-final': 'blErrNotFinal', 'patient-not-found': 'errGeneric', 'ipd-final-bill': 'fbErrUseStay',
};
export function billingProblem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    if (e.status === 403) return t('errForbidden', lang);
    const k = CODES[e.code];
    if (k) return t(k, lang);
    if (e.status === 400) return t('errRxInput', lang);
  }
  return t('errGeneric', lang);
}

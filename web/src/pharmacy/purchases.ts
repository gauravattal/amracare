// DEV-035 goods receipt on the web: a line's amount worked out exactly as the server does (integer paise, half-up),
// form checks and error words. No React (tested in purchases.test.ts). The server's figures are the ones saved.
import { ApiProblem } from '../api/client';
import { t, type Key, type Lang } from '../i18n';

const RUPEES = /^\d{1,8}(\.\d{1,2})?$/;
const PERCENT = /^\d{1,3}(\.\d{1,2})?$/;

/** "12.5" → 1250n paise; null when it is not a rupee amount. */
export function paise(s: string): bigint | null {
  const v = s.trim();
  if (!RUPEES.test(v)) return null;
  const [r, p = ''] = v.split('.');
  return BigInt(r) * 100n + BigInt((p + '00').slice(0, 2));
}

/** "12.5" → 1250n hundredths of a percent; null when it is not one from 0 to max. */
function hundredths(s: string, max: number): bigint | null {
  const v = s.trim() === '' ? '0' : s.trim();
  if (!PERCENT.test(v)) return null;
  const [r, p = ''] = v.split('.');
  const n = BigInt(r) * 100n + BigInt((p + '00').slice(0, 2));
  return n > BigInt(max * 100) ? null : n;
}

const halfUp = (num: bigint, den: bigint): bigint => (num * 2n + den) / (den * 2n);

/** Packs × rate, less the discount, plus GST, each rounded half-up to the paisa (as Purchases.receive does). */
export function lineAmount(qtyPacks: number, rate: string, discountPct: string, gstRate: string): bigint | null {
  const r = paise(rate), d = hundredths(discountPct, 100), g = hundredths(gstRate, 40);
  if (r === null || d === null || g === null || !Number.isInteger(qtyPacks) || qtyPacks < 0) return null;
  const after = halfUp(r * BigInt(qtyPacks) * (10000n - d), 10000n);
  return after + halfUp(after * g, 10000n);
}

export const rupeesText = (p: bigint): string => `${p / 100n}.${String(p % 100n).padStart(2, '0')}`;

export interface LineDraft { itemId: string; packId: string; qty: string; free: string; rate: string; discount: string; gst: string; batchNo: string; expiry: string; mrp: string; mrpPackId: string }

/** The first problem with a line before it is sent, or null. */
export function lineError(l: LineDraft): Key | null {
  if (!l.itemId || !l.packId || !l.mrpPackId) return 'errGrnItem';
  const q = Number(l.qty || '0'), f = Number(l.free || '0');
  if (!Number.isInteger(q) || !Number.isInteger(f) || q < 0 || f < 0 || q + f === 0) return 'errGrnLine';
  if (lineAmount(q, l.rate, l.discount, l.gst) === null) return 'errGrnLine';
  if (!/^[0-9A-Za-z/.-]{1,30}$/.test(l.batchNo.trim()) || !/^20\d{2}-(0[1-9]|1[0-2])$/.test(l.expiry)) return 'errGrnLine';
  if (paise(l.mrp) === null) return 'errMrp';
  return null;
}

const CODES: Record<string, Key> = {
  'rate-above-mrp': 'errRateAboveMrp', 'batch-mrp-differs': 'errBatchMrpDiffers', 'batch-expiry-differs': 'errBatchExpiryDiffers',
  'invoice-received': 'errInvoiceReceived', 'total-mismatch': 'errTotalMismatch', 'invoice-date-future': 'errInvoiceFuture',
  'batch-expired': 'errBatchExpired', 'supplier-exists': 'errSupplierExists', 'supplier-inactive': 'errSupplierOff', 'order-not-open': 'errOrderNotOpen',
};
export function purchaseProblem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    if (e.status === 403) return t('errForbidden', lang);
    const k = CODES[e.code];
    if (k) return t(k, lang);
    if (e.status === 400) return t('errRxInput', lang);
  }
  return t('errGeneric', lang);
}

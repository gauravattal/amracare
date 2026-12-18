// DEV-037 dispensing on the web: what to give for each prescription line, how a line reads, error words.
// No React (tested in dispense.test.ts). The server decides batches and prices.
import { ApiProblem } from '../api/client';
import type { RxLine } from '../api/generated/amracare';
import { t, type Key, type Lang } from '../i18n';

/** What is still to give for a line: the course less what was given, never below 0; empty when it cannot be worked out. */
export function toGive(l: Pick<RxLine, 'suggestedQty' | 'dispensedQty'>): string {
  if (l.suggestedQty == null) return '';
  return String(Math.max(0, l.suggestedQty - l.dispensedQty));
}

const FREQ: Record<string, Key> = { OD: 'dFreqOD', BD: 'dFreqBD', TDS: 'dFreqTDS', QID: 'dFreqQID', HS: 'dFreqHS', SOS: 'dFreqSOS', STAT: 'dFreqSTAT', WEEKLY: 'dFreqWEEKLY' };

/** "1 TABLET · three times a day · 5 days" */
export function doseText(l: Pick<RxLine, 'dose' | 'doseUnit' | 'frequency' | 'durationDays'>, lang: Lang): string {
  const parts = [`${Number(l.dose)} ${l.doseUnit.toLowerCase()}`, FREQ[l.frequency] ? t(FREQ[l.frequency], lang) : l.frequency];
  if (l.durationDays) parts.push(`${l.durationDays} ${t('dDays', lang)}`);
  return parts.join(' · ');
}

const CODES: Record<string, Key> = {
  'rx-changed': 'errRxChangedDispense', 'rx-required': 'errRxRequired', 'batch-expired': 'errBatchExpired', 'batch-recalled': 'errBatchRecalled',
  'location-quarantine': 'errQuarantine', 'stock-insufficient': 'errStockShort', 'not-whole-packs': 'stNotWhole',
  'substitution-reason': 'errSubReason', 'substitute-differs': 'errSubDiffers', 'approver-same-person': 'errSamePerson',
  'write-off-decided': 'errWriteOffDecided',
  'not-sealed': 'errNotSealed', 'return-too-many': 'errReturnTooMany', 'return-window-passed': 'errReturnWindow', 'return-batch-unusable': 'errReturnBatch',
  'dispensation-not-found': 'errDispNotFound', 'location-counting': 'errCounting', 'count-open': 'errCountOpen', 'count-incomplete': 'errCountIncomplete',
  'count-changed': 'errCountChanged', 'count-not-open': 'errCountChanged', 'count-not-submitted': 'errCountChanged',
};

/** Units to return as typed: a whole multiple of the sealed pack, at most what is left; null when fine. */
export function returnError(qty: string, left: number, packUnits: number): Key | null {
  if (qty.trim() === '') return null;
  const n = Number(qty);
  if (!Number.isInteger(n) || n < 0) return 'errRxInput';
  if (n > left) return 'errReturnTooMany';
  if (n % packUnits !== 0) return 'errNotSealed';
  return null;
}
export function dispenseProblem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    if (e.status === 403) return t('errForbidden', lang);
    const k = CODES[e.code];
    if (k) return t(k, lang);
    if (e.status === 400) return t('errRxInput', lang);
  }
  return t('errGeneric', lang);
}

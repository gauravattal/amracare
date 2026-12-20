// DEV-041 payments on the web (handbook 9x): change to give back for cash, which payments the counter may take now,
// and error words. No React (tested in payments.test.ts). The server's figures are the ones saved.
import { ApiProblem } from '../api/client';
import type { Account } from '../api/generated/amracare';
import { t, type Key, type Lang } from '../i18n';
import { paise, rupeesText } from '../pharmacy/purchases';

/** Cash: what to give back when the patient hands over `received` for `amount`; null when it is not enough or not money. */
export function changeDue(amount: string, received: string): string | null {
  const a = paise(amount), r = paise(received);
  if (a === null || r === null || r < a) return null;
  return rupeesText(r - a);
}

/** A rupee amount between 0.01 and `most`, or null. */
export function amountOk(amount: string, most: string): boolean {
  const a = paise(amount), m = paise(most);
  return a !== null && m !== null && a > 0n && a <= m;
}

export const isZero = (rupees: string): boolean => paise(rupees) === 0n;

/** What the counter can do on this bill now. EC-37: while a UPI payment waits, nothing else is collected or refunded. */
export function canCollect(a: Account): boolean { return a.billStatus === 'FINAL' && !a.pendingUpi && !isZero(a.due); }
export function canRefund(a: Account): boolean { return !a.pendingUpi && !isZero(a.toRefund); }

/** How often the counter asks about a waiting UPI payment (the gateway's webhook usually answers first). */
export const UPI_CHECK_MS = 5_000;

const CODES: Record<string, Key> = {
  'bill-not-final': 'pyErrNotFinal', 'upi-pending': 'pyErrPending', 'more-than-due': 'pyErrMoreThanDue', 'bad-amount': 'pyErrAmount',
  'card-reference-needed': 'pyErrCardRef', 'credit-note-used': 'pyErrNoteUsed', 'credit-note-other-patient': 'pyErrNoteOther',
  'credit-note-not-found': 'pyErrNoteOther', 'refund-too-big': 'pyErrRefund', 'payment-not-pending': 'pyErrNotPending', 'payment-not-paid': 'errGeneric',
  'refund-needs-transfer': 'acErrNeedsTransfer', 'approver-same-person': 'acErrSamePerson', 'credit-too-big': 'acErrCreditTooBig', 'credit-note-decided': 'acErrDecided',
  'refund-request-decided': 'acErrDecided', 'refund-not-approved': 'acErrNotApproved', 'no-balance': 'acErrNoBalance', 'more-than-balance': 'acErrMoreThanBalance',
  'nothing-to-settle': 'acErrNothingToSettle',
};
export function paymentProblem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    if (e.status === 403) return t('errForbidden', lang);
    const k = CODES[e.code];
    if (k) return t(k, lang);
    if (e.status === 400) return t('pyErrAmount', lang);
  }
  return t('errGeneric', lang);
}

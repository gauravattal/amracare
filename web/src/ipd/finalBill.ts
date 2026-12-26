// DEV-060 rules for the stay's final bill (handbook 9at): the server works out the payer's and the patient's shares;
// the screen only shows them, sends back the share it showed when finalising, and words the refusals.
import { ApiProblem } from '../api/client';
import { t, type Key, type Lang } from '../i18n';

const CODES: Record<string, Key> = {
  'not-discharged': 'fbErrNotDischarged', 'preauth-waiting': 'fbErrWaiting', 'split-changed': 'fbErrSplit', 'bill-changed': 'blErrChanged',
  'bill-not-draft': 'blErrNotDraft', 'no-final-bill': 'fbErrNoBill', 'bill-final': 'fbErrFinal', 'preauth-exists': 'paErrExists',
  'no-preauth': 'paErrNone', 'payer-off': 'paErrPayerOff', 'payer-exists': 'paErrPayerExists', 'rejected-amount': 'paErrRejected', 'bad-amount': 'paErrAmount',
  'line-not-found': 'blErrChanged', 'documents-missing': 'paPapersFirst', 'preauth-waiting-answer': 'paWaiting', 'enhancement-not-more': 'paErrMore',
  'no-request-waiting': 'paErrNoRequest', 'document-exists': 'paErrPaperExists', 'coverage-not-usable': 'cvErrNotUsable', 'preauth-needs-payer': 'paErrStart',
};
export function finalBillProblem(x: unknown, lang: Lang): string {
  if (x instanceof ApiProblem) {
    if (x.status === 403) return t('errForbidden', lang);
    const k = CODES[x.code];
    if (k) return t(k, lang);
    if (x.status === 400) return t('errRxInput', lang);
  }
  return t('errGeneric', lang);
}

/** An approval in whole rupees ("40000"), as the payer's letter gives it; commas and a ₹ are allowed. */
export function approvedRupees(typed: string): string | null {
  const s = typed.replace(/[₹,\s]/g, '');
  return /^\d{1,8}$/.test(s) ? String(Number(s)) : null;
}

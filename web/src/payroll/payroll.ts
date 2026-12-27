// DEV-079 payroll on the screen (handbook 9bd): the month's name and the refusals. No React (tested in payroll.test.ts).
import { ApiProblem } from '../api/client';
import { t, type Key, type Lang } from '../i18n';

export function monthName(month: string, lang: Lang): string {
  const [y, m] = month.split('-').map(Number);
  const locale = lang === 'mr' ? 'mr-IN' : lang === 'hi' ? 'hi-IN' : 'en-IN';
  return new Intl.DateTimeFormat(locale, { month: 'long', year: 'numeric', timeZone: 'UTC' }).format(new Date(Date.UTC(y, m - 1, 1)));
}

/** The month before the one a day falls in: the usual month to pay. */
export function lastMonth(isoDay: string): string {
  const [y, m] = isoDay.split('-').map(Number);
  return m === 1 ? `${y - 1}-12` : `${y}-${String(m - 1).padStart(2, '0')}`;
}

const CODES: Record<string, Key> = {
  'setting-changed': 'roErrStale', 'staff-changed': 'roErrStale', 'staff-not-found': 'roErrStaff', 'left-before-joined': 'pyErrLeft', 'month-paid': 'pyErrPaid',
  'basic-needed': 'pyErrBasic', 'salary-exists': 'pyErrSalaryExists', 'month-future': 'pyErrFuture', 'run-exists': 'pyErrRunExists', 'run-decided': 'pyErrDecided',
  'run-not-found': 'pyErrDecided',
};
export function payrollProblem(x: unknown, lang: Lang): string {
  if (x instanceof ApiProblem) {
    if (x.status === 403) return t('errForbidden', lang);
    if (x.status === 400) return t('pyErrInput', lang);
    const k = CODES[x.code];
    if (k) return t(k, lang);
  }
  return t('errGeneric', lang);
}

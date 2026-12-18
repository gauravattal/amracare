// DEV-033 lab tests and investigations on the web: words for categories and states, the file check before upload,
// upload ids, and error words. No React (tested in lab.test.ts). The server checks the file again from its bytes.
import { ApiProblem, apiBlob } from '../api/client';
import type { LabItem, LabTest } from '../api/generated/amracare';
import { t, type Key, type Lang } from '../i18n';

export type LabCategory = LabTest['category'];
const CATEGORY: Record<LabCategory, Key> = { BLOOD: 'lcBlood', URINE: 'lcUrine', STOOL: 'lcStool', IMAGING: 'lcImaging', CARDIAC: 'lcCardiac', OTHER: 'lcOther' };
export const categoryText = (c: LabCategory, lang: Lang): string => t(CATEGORY[c], lang);
export const LAB_CATEGORIES = Object.keys(CATEGORY) as LabCategory[];

const STATUS: Record<LabItem['status'], Key> = { ORDERED: 'lsOrdered', RESULTED: 'lsResulted', CANCELLED: 'lsCancelled' };
export const labStatusText = (s: LabItem['status'], lang: Lang): string => t(STATUS[s], lang);

export const MAX_FILE = 10 * 1024 * 1024;
const TYPES = ['application/pdf', 'image/jpeg', 'image/png'];

/** A word key for what is wrong with a chosen file, or null. Name and type are only hints; the server reads the bytes. */
export function fileProblem(f: { size: number; type: string; name: string } | null | undefined): Key | null {
  if (!f) return 'errLabFileMissing';
  if (f.size === 0) return 'errLabFileMissing';
  if (f.size > MAX_FILE) return 'errLabFileTooLarge';
  if (f.type && !TYPES.includes(f.type) && !/\.(pdf|jpe?g|png)$/i.test(f.name)) return 'errLabFileType';
  return null;
}

/** A fresh id for one upload attempt; a retry of the same attempt reuses it, so the result is saved once. */
export const newUploadId = (): string => `up-${crypto.randomUUID().replace(/-/g, '').slice(0, 24)}`;

/** "1.2 MB", "340 kB" */
export const sizeText = (bytes: number): string => (bytes >= 1024 * 1024 ? `${(bytes / 1024 / 1024).toFixed(1)} MB` : `${Math.max(1, Math.round(bytes / 1024))} kB`);

/** Opens a result file in a new tab (the tab is opened at the click, so browsers allow it). */
export async function openResult(resultId: string): Promise<void> {
  const tab = window.open('', '_blank');
  try {
    const url = URL.createObjectURL(await apiBlob(`/api/lab-results/${resultId}/file`));
    if (tab) tab.location.href = url;
    else window.location.assign(url);
  } catch (e) { tab?.close(); throw e; }
}

const CODES: Record<string, Key> = {
  'lab-test-twice': 'errLabTwice', 'lab-already-ordered': 'errLabAlready', 'lab-test-inactive': 'errLabInactive', 'lab-not-open': 'errLabNotOpen',
  'lab-cancelled': 'errLabCancelled', 'lab-file-type': 'errLabFileType', 'lab-file-too-large': 'errLabFileTooLarge', 'too-large': 'errLabFileTooLarge',
  'lab-file-empty': 'errLabFileMissing', 'lab-date-future': 'errLabDateFuture', 'lab-correction-reason': 'errLabCorrection',
  'lab-result-replaced': 'errLabReplaced', 'lab-already-reviewed': 'errLabReviewed', 'lab-test-exists': 'errLabTestExists',
  'lab-test-changed': 'errDrugChanged', 'lab-code-fixed': 'errLabCodeFixed',
};
export function labProblem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    if (e.status === 403) return t('errForbidden', lang);
    if (e.status === 413) return t('errLabFileTooLarge', lang);
    const k = CODES[e.code];
    if (k) return t(k, lang);
    if (e.status === 400) return t('errRxInput', lang);
  }
  return t('errGeneric', lang);
}

// DEV-029 vitals on the web: form rules, unit conversion and how flags read. No React (tested in vitals.test.ts).
// The server checks every value again and decides the flags (VitalRanges).
import { ApiProblem } from '../api/client';
import type { NewVitals, Reading, TriageLine, VitalFlag } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';

export type TempUnit = 'F' | 'C';
export interface VitalsForm {
  temp: string; unit: TempUnit; pulse: string; resp: string; sys: string; dia: string; spo2: string;
  weight: string; height: string; glucose: string; fasting: boolean; pain: string; note: string;
}
export const emptyVitals = (unit: TempUnit = 'F'): VitalsForm =>
  ({ temp: '', unit, pulse: '', resp: '', sys: '', dia: '', spo2: '', weight: '', height: '', glucose: '', fasting: false, pain: '', note: '' });

/** °F to °C, one decimal (Indian clinics usually read °F). */
export const fToC = (f: number): number => Math.round(((f - 32) * 5) / 9 * 10) / 10;
export const cToF = (c: number): number => Math.round((c * 9 / 5 + 32) * 10) / 10;

type Field = Exclude<keyof VitalsForm, 'unit' | 'fasting' | 'note'>;
const LIMITS: Record<Field, { label: Key; min: number; max: number; decimals: number }> = {
  temp: { label: 'vTemp', min: 30, max: 45, decimals: 1 },          // °C; °F limits are worked out below
  pulse: { label: 'vPulse', min: 20, max: 250, decimals: 0 },
  resp: { label: 'vResp', min: 4, max: 100, decimals: 0 },
  sys: { label: 'vBpUpper', min: 40, max: 300, decimals: 0 },
  dia: { label: 'vBpLower', min: 20, max: 200, decimals: 0 },
  spo2: { label: 'vSpo2', min: 50, max: 100, decimals: 0 },
  weight: { label: 'vWeight', min: 0.3, max: 350, decimals: 2 },
  height: { label: 'vHeight', min: 20, max: 250, decimals: 1 },
  glucose: { label: 'vGlucose', min: 10, max: 1000, decimals: 0 },
  pain: { label: 'vPain', min: 0, max: 10, decimals: 0 },
};

/** The request, or the problems in field order (keyed by field). */
export function toRequest(f: VitalsForm, patientId: string, tokenId: string | undefined, lang: Lang):
  { ok: true; body: NewVitals } | { ok: false; errors: Partial<Record<Field | 'form', string>> } {
  const errors: Partial<Record<Field | 'form', string>> = {};
  const num: Partial<Record<Field, number>> = {};
  for (const k of Object.keys(LIMITS) as Field[]) {
    const text = f[k].trim().replace(',', '.');
    if (!text) continue;
    let { min, max } = LIMITS[k];
    if (k === 'temp' && f.unit === 'F') { min = 86; max = 113; }
    const v = Number(text);
    const places = (text.split('.')[1] ?? '').length;
    if (!Number.isFinite(v) || v < min || v > max || places > Math.max(LIMITS[k].decimals, k === 'temp' ? 1 : 0)) {
      errors[k] = fill(t('errVitalRange', lang), { field: t(LIMITS[k].label, lang), min, max });
      continue;
    }
    num[k] = v;
  }
  if (Object.keys(errors).length) return { ok: false, errors };
  if (Object.keys(num).length === 0) return { ok: false, errors: { form: t('errVitalsEmpty', lang) } };
  if ((num.sys == null) !== (num.dia == null)) return { ok: false, errors: { [num.sys == null ? 'sys' : 'dia']: t('errBpIncomplete', lang) } };
  if (num.sys != null && num.dia != null && num.sys <= num.dia) return { ok: false, errors: { sys: t('errBpOrder', lang) } };
  const temperatureC = num.temp == null ? undefined : f.unit === 'F' ? fToC(num.temp) : num.temp;
  return { ok: true, body: {
    patientId, tokenId, temperatureC, pulse: num.pulse, respiratoryRate: num.resp, systolic: num.sys, diastolic: num.dia,
    spo2: num.spo2, weightKg: num.weight, heightCm: num.height, glucoseMgDl: num.glucose,
    glucoseFasting: num.glucose != null ? f.fasting : undefined, painScore: num.pain, note: f.note.trim() || undefined,
  } };
}

export const isCritical = (level: string): boolean => level === 'CRITICAL_LOW' || level === 'CRITICAL_HIGH';
export const isFlagged = (level: string): boolean => level !== 'NORMAL';
export const levelClass = (level: string): string => (isCritical(level) ? 'flag critical' : isFlagged(level) ? 'flag warn' : 'flag ok');

/** "SpO₂ 86 % · Very low" */
export const flagText = (f: VitalFlag, lang: Lang): string =>
  `${t(`m${f.measure}` as Key, lang)} ${f.value} · ${t(`lv${f.level}` as Key, lang)}`;

/** Only the values out of range, the most serious first. */
export function abnormal(r: Reading | undefined | null): VitalFlag[] {
  if (!r) return [];
  const rank = (l: string) => (isCritical(l) ? 0 : 1);
  return r.assessment.filter((f) => isFlagged(f.level)).sort((a, b) => rank(a.level) - rank(b.level));
}

/** "52 y, Female (about)" · "8 m, Male" */
export function ageSex(l: Pick<TriageLine, 'ageYears' | 'ageMonths' | 'ageEstimated' | 'sex'>, lang: Lang): string {
  const age = l.ageMonths == null ? null : l.ageMonths < 24 ? fill(t('ageMonthsShort', lang), { n: l.ageMonths })
    : fill(t('ageYearsShort', lang), { n: l.ageYears ?? Math.floor(l.ageMonths / 12) });
  const parts = [age, l.sex ? t(`sex${l.sex}` as Key, lang) : null].filter(Boolean).join(', ');
  return l.ageEstimated && age ? `${parts} ${t('ageAbout', lang)}` : parts;
}

/** "38.9 °C (102.0 °F)" */
export const tempText = (c: number): string => `${c.toFixed(1)} °C (${cToF(c).toFixed(1)} °F)`;

const CODES: Record<string, Key> = {
  'vitals-empty': 'errVitalsEmpty', 'bp-incomplete': 'errBpIncomplete', 'bp-order': 'errBpOrder',
  'patient-merged': 'errPatientMerged', 'already-voided': 'errAlreadyVoided', 'token-patient-mismatch': 'errGeneric',
};
export function vitalsProblem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    if (e.status === 403) return t('errForbidden', lang);
    const k = CODES[e.code];
    if (k) return t(k, lang);
  }
  return t('errGeneric', lang);
}

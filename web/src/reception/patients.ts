// DEV-022 Reception: the form rules, kept apart from the screen so they are easy to test (patients.test.ts).
// The server checks everything again; these only give the receptionist a quick, translated answer.
import { ApiProblem } from '../api/client';
import type { NewPatient, PatientDetail, PatientSummary, PatientUpdate } from '../api/generated/amracare';
import type { Key, Lang } from '../i18n';
import { t } from '../i18n';

export type Mode = 'regular' | 'unknown' | 'newborn';
export type Sex = 'MALE' | 'FEMALE' | 'OTHER' | 'UNKNOWN';
export type Relation = 'SELF' | 'PARENT' | 'SPOUSE' | 'CHILD' | 'RELATIVE' | 'OTHER';
export const SEXES: readonly Sex[] = ['FEMALE', 'MALE', 'OTHER', 'UNKNOWN'];
export const RELATIONS: readonly Relation[] = ['SELF', 'PARENT', 'SPOUSE', 'CHILD', 'RELATIVE', 'OTHER'];

export interface PatientForm {
  mode: Mode;
  fullName: string;
  sex: Sex | '';
  onlyAge: boolean;
  dateOfBirth: string;   // yyyy-mm-dd from <input type="date">
  age: string;
  phone: string;
  phoneRelation: Relation;
  locality: string;
  language: Lang;
  allergies: string;     // comma separated
  mother: PatientSummary | null;
  confirmedNew: boolean;
}

export const emptyForm = (language: Lang = 'mr'): PatientForm => ({
  mode: 'regular', fullName: '', sex: '', onlyAge: false, dateOfBirth: '', age: '', phone: '', phoneRelation: 'SELF',
  locality: '', language, allergies: '', mother: null, confirmedNew: false,
});

export function formFrom(p: PatientDetail): PatientForm {
  return {
    ...emptyForm(p.preferredLanguage),
    fullName: p.unknown ? '' : p.fullName,
    sex: (p.sex ?? '') as Sex | '',
    onlyAge: p.birthDateEstimated,
    dateOfBirth: p.birthDateEstimated ? '' : p.birthDate ?? '',
    age: p.birthDateEstimated && p.ageYears != null ? String(p.ageYears) : '',
    phone: p.phone ? localMobile(p.phone) : '',
    phoneRelation: (p.phoneRelation ?? 'SELF') as Relation,
    locality: p.locality ?? '',
    allergies: (p.allergies ?? []).join(', '),
  };
}

/** +919800011001 → 98000 11001, the way it is said and written at the counter. */
export function localMobile(e164: string): string {
  const d = e164.replace(/^\+91/, '');
  return d.length === 10 ? `${d.slice(0, 5)} ${d.slice(5)}` : e164;
}

/** Accepts 10 digits with spaces, dashes, a leading 0 or +91; Indian mobiles start with 6 to 9. */
export function validMobile(raw: string): boolean {
  const d = raw.replace(/[\s\-()]/g, '').replace(/^(\+91|0091|91(?=\d{10}$)|0(?=\d{10}$))/, '');
  return /^[6-9]\d{9}$/.test(d);
}

export const splitAllergies = (s: string): string[] =>
  [...new Set(s.split(/[,;\n]/).map((a) => a.trim()).filter(Boolean))].slice(0, 20);

/** The first problem with the form, or null when it can be sent. */
export function formError(f: PatientForm, needsConfirm: boolean): Key | null {
  if (f.mode === 'newborn' && !f.mother) return 'errMother';
  if (f.mode === 'regular' && !f.fullName.trim()) return 'errNameRequired';
  if (!f.sex) return 'errSexRequired';
  const ageOk = f.age.trim() !== '' && Number.isInteger(Number(f.age)) && Number(f.age) >= 0 && Number(f.age) <= 120;
  if (f.mode === 'unknown' && !ageOk) return 'errAgeRequired';
  if (f.mode === 'regular' && (f.onlyAge ? !ageOk : !f.dateOfBirth)) return 'errBirthRequired';
  if (f.mode !== 'unknown' && f.phone.trim() && !validMobile(f.phone)) return 'errPhone';
  if (needsConfirm && !f.confirmedNew) return 'errDuplicates';
  return null;
}

export function toNewPatient(f: PatientForm): NewPatient {
  const sex = f.sex as Sex;
  if (f.mode === 'unknown') return { unknown: true, sex, ageYears: Number(f.age) };
  const base: NewPatient = {
    sex,
    fullName: f.fullName.trim() || undefined,
    phone: f.phone.trim() || undefined,
    phoneRelation: f.phone.trim() ? f.phoneRelation : undefined,
    locality: f.locality.trim() || undefined,
    preferredLanguage: f.language,
    allergies: splitAllergies(f.allergies),
  };
  if (f.mode === 'newborn') return { ...base, newbornOfId: f.mother?.id, phoneRelation: f.phone.trim() ? f.phoneRelation : undefined };
  return {
    ...base,
    ...(f.onlyAge ? { ageYears: Number(f.age) } : { dateOfBirth: f.dateOfBirth }),
    confirmedNew: f.confirmedNew || undefined,
  };
}

export function toUpdate(f: PatientForm, version: number): PatientUpdate {
  return {
    fullName: f.fullName.trim(),
    sex: f.sex as Sex,
    ...(f.onlyAge ? { ageYears: Number(f.age) } : { dateOfBirth: f.dateOfBirth }),
    phone: f.phone.trim() || undefined,
    phoneRelation: f.phone.trim() ? f.phoneRelation : undefined,
    locality: f.locality.trim() || undefined,
    preferredLanguage: f.language,
    allergies: splitAllergies(f.allergies),
    version,
  };
}

/** Enough typed to look for duplicates: a name of 3+ letters, or a valid mobile. */
export const duplicateCheckReady = (f: PatientForm): boolean =>
  f.mode === 'regular' && (f.fullName.trim().length >= 3 || validMobile(f.phone));

export function ageText(p: { ageYears?: number | null; ageEstimated?: boolean; birthDateEstimated?: boolean }, lang: Lang): string {
  if (p.ageYears == null) return '';
  const est = p.ageEstimated ?? p.birthDateEstimated;
  return `${p.ageYears} ${t('years', lang)}${est ? ` (${t('estimated', lang)})` : ''}`;
}

export const sexText = (s: string | null | undefined, lang: Lang): string =>
  s ? t(`sex${s}` as Key, lang) : '';

export const reasonText = (r: string, lang: Lang): string => {
  const k = `reason${r.replace(/-/g, '_')}`;
  try { return t(k as Key, lang) ?? r; } catch { return r; }
};

const CODES: Record<string, Key> = {
  'name-required': 'errNameRequired',
  'birth-required': 'errBirthRequired',
  'age-required': 'errAgeRequired',
  'phone-invalid': 'errPhone',
  'mother-not-found': 'errMother',
  'possible-duplicates': 'errDuplicates',
  'changed-by-someone-else': 'errStale',
  'series-not-set-up': 'errSeries',
  forbidden: 'errForbidden',
};

/** A translated message for an API error. The server's own English detail is used for codes we do not know. */
export function problemText(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    const k = CODES[e.code];
    if (k) return t(k, lang);
    if (e.problem.detail && lang === 'en') return e.problem.detail;
  }
  return t('errGeneric', lang);
}

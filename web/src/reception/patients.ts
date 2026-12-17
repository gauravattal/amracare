// DEV-022 Reception: the form rules, kept apart from the screen so they are easy to test (patients.test.ts).
// The server checks everything again; these only give the receptionist a quick, translated answer.
import { ApiProblem } from '../api/client';
import type { NewLink, NewPatient, PatientDetail, PatientSummary, PatientUpdate } from '../api/generated/amracare';
import type { Key, Lang } from '../i18n';
import { t } from '../i18n';

export type Mode = 'regular' | 'unknown' | 'newborn';
export type Sex = 'MALE' | 'FEMALE' | 'OTHER' | 'UNKNOWN';
export type Relation = 'SELF' | 'PARENT' | 'SPOUSE' | 'CHILD' | 'RELATIVE' | 'OTHER';
export const SEXES: readonly Sex[] = ['FEMALE', 'MALE', 'OTHER', 'UNKNOWN'];
export const RELATIONS: readonly Relation[] = ['SELF', 'PARENT', 'SPOUSE', 'CHILD', 'RELATIVE', 'OTHER'];
/** DEV-023: "<person> is the patient's <kin>" (server enum Relation). */
export type Kin = NewLink['relation'];
export const KINS: readonly Kin[] = ['MOTHER', 'FATHER', 'PARENT', 'SPOUSE', 'CHILD', 'SIBLING', 'GRANDPARENT', 'GRANDCHILD',
  'LEGAL_GUARDIAN', 'CAREGIVER', 'RELATIVE', 'OTHER'];
export type Consent = '' | 'SIGNED_FORM' | 'VERBAL_WITNESSED';
export const CONSENTS: readonly Consent[] = ['', 'SIGNED_FORM', 'VERBAL_WITNESSED'];
export const ADULT_AGE = 18;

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
  // DEV-023 (EC-07)
  lacksCapacity: boolean;
  capacityNote: string;
  guardianName: string;
  guardianPhone: string;
  guardianKin: Kin;
  consent: Consent;
  idChecked: boolean;
}

export const emptyForm = (language: Lang = 'mr'): PatientForm => ({
  mode: 'regular', fullName: '', sex: '', onlyAge: false, dateOfBirth: '', age: '', phone: '', phoneRelation: 'SELF',
  locality: '', language, allergies: '', mother: null, confirmedNew: false,
  lacksCapacity: false, capacityNote: '', guardianName: '', guardianPhone: '', guardianKin: 'MOTHER', consent: '', idChecked: false,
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
    lacksCapacity: !!p.lacksCapacity,
    capacityNote: p.capacityNote ?? '',
  };
}

/** Age in whole years from the form (date of birth or age), or null when neither is filled in. */
export function formAge(f: PatientForm, today = new Date()): number | null {
  if (f.mode === 'newborn') return 0;
  if (f.mode === 'unknown' || f.onlyAge) return f.age.trim() === '' || Number.isNaN(Number(f.age)) ? null : Number(f.age);
  if (!f.dateOfBirth) return null;
  const [y, m, d] = f.dateOfBirth.split('-').map(Number);
  let age = today.getFullYear() - y;
  if (today.getMonth() + 1 < m || (today.getMonth() + 1 === m && today.getDate() < d)) age--;
  return age;
}

/** EC-07: a child or a patient who cannot decide gets the guardian section on the form. Unknown patients do not. */
export function formNeedsGuardian(f: PatientForm, today = new Date()): boolean {
  if (f.mode === 'unknown') return false;
  if (f.lacksCapacity) return true;
  const age = formAge(f, today);
  return age != null && age < ADULT_AGE;
}

/** The guardian link sent with a registration, or undefined (none given; for a newborn the server links the mother). */
export function guardianFrom(f: PatientForm, today = new Date()): NewLink | undefined {
  const consent = f.consent ? { consentMethod: f.consent, identityChecked: f.idChecked } : {};
  if (f.mode === 'newborn') {
    if (!f.mother || !f.consent || (f.mother.ageYears ?? ADULT_AGE) < ADULT_AGE) return undefined;
    return { relatedPatientId: f.mother.id, relation: 'MOTHER', guardian: true, ...consent };
  }
  if (!formNeedsGuardian(f, today) || !f.guardianName.trim()) return undefined;
  const phone = f.guardianPhone.trim() || (f.phoneRelation !== 'SELF' ? f.phone.trim() : '');
  return { name: f.guardianName.trim(), phone: phone || undefined, relation: f.guardianKin, guardian: true, ...consent };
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
  if (f.mode !== 'unknown' && f.lacksCapacity && !f.capacityNote.trim()) return 'errCapacityNote';
  if (f.guardianPhone.trim() && !validMobile(f.guardianPhone)) return 'errPhone';
  if (f.consent && !f.idChecked) return 'errIdCheck';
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
  const guardian = guardianFrom(f);
  if (f.mode === 'newborn') return { ...base, newbornOfId: f.mother?.id, phoneRelation: f.phone.trim() ? f.phoneRelation : undefined, guardian };
  return {
    ...base,
    ...(f.onlyAge ? { ageYears: Number(f.age) } : { dateOfBirth: f.dateOfBirth }),
    confirmedNew: f.confirmedNew || undefined,
    ...(f.lacksCapacity ? { lacksCapacity: true, capacityNote: f.capacityNote.trim() } : {}),
    guardian,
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
    lacksCapacity: f.lacksCapacity,
    capacityNote: f.lacksCapacity ? f.capacityNote.trim() : undefined,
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
  'capacity-note-required': 'errCapacityNote',
  'identity-not-checked': 'errIdCheck',
  'link-person-required': 'errLinkPerson',
  'guardian-not-needed': 'errGuardianNotNeeded',
  'guardian-must-be-adult': 'errGuardianAdult',
  'already-linked': 'errAlreadyLinked',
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

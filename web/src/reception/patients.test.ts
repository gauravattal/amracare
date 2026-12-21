import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import { ageText, duplicateCheckReady, emptyForm, formAge, formError, formFrom, formNeedsGuardian, guardianFrom, localMobile,
  problemText, reasonText, splitAllergies, toNewPatient, toUpdate, validMobile } from './patients';

const form = (o: Partial<ReturnType<typeof emptyForm>> = {}) => ({ ...emptyForm(), ...o });

describe('reception form rules', () => {
  it('accepts Indian mobiles in the ways people write them', () => {
    for (const ok of ['9800011001', '98000 11001', '+91 98000-11001', '098000 11001', '919800011001']) expect(validMobile(ok), ok).toBe(true);
    for (const bad of ['12345', '5800011001', '98000110011', 'abc']) expect(validMobile(bad), bad).toBe(false);
    expect(localMobile('+919800011001')).toBe('98000 11001');
  });

  it('asks for the first missing thing', () => {
    expect(formError(form(), false)).toBe('errNameRequired');
    expect(formError(form({ fullName: 'Meena Kale' }), false)).toBe('errSexRequired');
    expect(formError(form({ fullName: 'Meena Kale', sex: 'FEMALE' }), false)).toBe('errBirthRequired');
    expect(formError(form({ fullName: 'Meena Kale', sex: 'FEMALE', onlyAge: true, age: '200' }), false)).toBe('errBirthRequired');
    expect(formError(form({ fullName: 'Meena Kale', sex: 'FEMALE', dateOfBirth: '1988-03-14', phone: '123' }), false)).toBe('errPhone');
    expect(formError(form({ fullName: 'Meena Kale', sex: 'FEMALE', dateOfBirth: '1988-03-14' }), true)).toBe('errDuplicates');
    expect(formError(form({ fullName: 'Meena Kale', sex: 'FEMALE', dateOfBirth: '1988-03-14', confirmedNew: true }), true)).toBeNull();
  });

  it('EC-03: no phone is fine', () =>
    expect(formError(form({ fullName: 'Shantabai Dhote', sex: 'FEMALE', onlyAge: true, age: '78' }), false)).toBeNull());

  it('EC-04: unknown patient needs sex and an approximate age only', () => {
    const f = form({ mode: 'unknown', sex: 'MALE', fullName: 'ignored', phone: '9800011001' });
    expect(formError(f, false)).toBe('errAgeRequired');
    expect(toNewPatient({ ...f, age: '40' })).toEqual({ unknown: true, sex: 'MALE', ageYears: 40 });
  });

  it('EC-05: only the age is sent when only the age is known', () => {
    const p = toNewPatient(form({ fullName: ' Laxmibai  Mohod ', sex: 'FEMALE', onlyAge: true, age: '70', dateOfBirth: '1950-01-01' }));
    expect(p.ageYears).toBe(70);
    expect(p.dateOfBirth).toBeUndefined();
    expect(p.fullName).toBe('Laxmibai  Mohod');
  });

  it('EC-06: a newborn needs the mother, not a name or birth date', () => {
    const mother = { id: 'm1', fullName: 'Pallavi Charpe', number: 'X', ageEstimated: false, newborn: false, unknown: false };
    expect(formError(form({ mode: 'newborn', sex: 'FEMALE' }), false)).toBe('errMother');
    const f = form({ mode: 'newborn', sex: 'FEMALE', mother });
    expect(formError(f, false)).toBeNull();
    expect(toNewPatient(f)).toMatchObject({ sex: 'FEMALE', newbornOfId: 'm1' });
    expect(toNewPatient(f).fullName).toBeUndefined();
  });

  it('cleans allergies and sends the phone relation only with a phone', () => {
    expect(splitAllergies('Penicillin, sulfa ,, Penicillin; dust')).toEqual(['Penicillin', 'sulfa', 'dust']);
    expect(toNewPatient(form({ fullName: 'A B', sex: 'MALE', dateOfBirth: '2000-01-01' })).phoneRelation).toBeUndefined();
    expect(toNewPatient(form({ fullName: 'A B', sex: 'MALE', dateOfBirth: '2000-01-01', phone: '9800011001', phoneRelation: 'PARENT' })).phoneRelation).toBe('PARENT');
  });

  it('edits round-trip through the form', () => {
    const f = formFrom({ id: 'p', number: 'N', fullName: 'Ramesh Ingole', sex: 'MALE', birthDate: '1984-01-01', birthDateEstimated: true,
      ageYears: 42, phone: '+919800077002', phoneRelation: 'SELF', preferredLanguage: 'hi', allergies: ['Sulfa'], unknown: false,
      registeredAt: '2026-12-01T10:00:00Z', version: 3, abhaStatus: 'NONE', registeredVia: 'DESK' });
    expect(f).toMatchObject({ fullName: 'Ramesh Ingole', onlyAge: true, age: '42', phone: '98000 77002', language: 'hi', allergies: 'Sulfa' });
    expect(toUpdate(f, 3)).toMatchObject({ fullName: 'Ramesh Ingole', ageYears: 42, phone: '98000 77002', version: 3, preferredLanguage: 'hi' });
    expect(formFrom({ id: 'u', number: 'T', fullName: 'Unknown male, about 40', birthDateEstimated: true, preferredLanguage: 'mr',
      allergies: [], unknown: true, registeredAt: '', version: 0, abhaStatus: 'NONE', registeredVia: 'DESK' }).fullName).toBe('');   // identify: start with an empty name
  });

  it('looks for duplicates once a name or mobile is typed', () => {
    expect(duplicateCheckReady(form({ fullName: 'Me' }))).toBe(false);
    expect(duplicateCheckReady(form({ fullName: 'Mee' }))).toBe(true);
    expect(duplicateCheckReady(form({ phone: '98000 11001' }))).toBe(true);
    expect(duplicateCheckReady(form({ mode: 'unknown', fullName: 'Meena' }))).toBe(false);
  });

  it('texts', () => {
    expect(ageText({ ageYears: 70, ageEstimated: true }, 'en')).toBe('70 yrs (estimated)');
    expect(ageText({ ageYears: 3, birthDateEstimated: false }, 'mr')).toBe('3 वर्षे');
    expect(reasonText('same-phone', 'en')).toBe('same mobile');
    expect(reasonText('something-new', 'en')).toBe('something-new');
    expect(problemText(new ApiProblem(422, { code: 'possible-duplicates' }), 'hi')).toContain('दोहरे');
    expect(problemText(new ApiProblem(422, { code: 'mother-merged', detail: 'Use the other one.' }), 'en')).toBe('Use the other one.');
    expect(problemText(new ApiProblem(422, { code: 'mother-merged', detail: 'Use the other one.' }), 'mr')).toContain('इंटरनेट');
    expect(problemText(new TypeError('fetch failed'), 'en')).toContain('internet');
  });
});

describe('EC-07 guardians on the registration form (DEV-023)', () => {
  const today = new Date(2026, 11, 17);   // 17 Dec 2026
  const kid = (o: Partial<ReturnType<typeof emptyForm>> = {}) =>
    form({ fullName: 'Siya Bhuyar', sex: 'FEMALE', dateOfBirth: '2019-03-02', phone: '9800100001', phoneRelation: 'PARENT', ...o });

  it('works out the age from the birth date or the age box', () => {
    expect(formAge(form({ dateOfBirth: '2008-12-17' }), today)).toBe(18);
    expect(formAge(form({ dateOfBirth: '2008-12-18' }), today)).toBe(17);
    expect(formAge(form({ onlyAge: true, age: '9' }), today)).toBe(9);
    expect(formAge(form(), today)).toBeNull();
    expect(formAge(form({ mode: 'newborn' }), today)).toBe(0);
  });

  it('asks for a guardian for children and patients who cannot decide, never for unknown patients', () => {
    expect(formNeedsGuardian(kid(), today)).toBe(true);
    expect(formNeedsGuardian(form({ dateOfBirth: '2008-12-17' }), today)).toBe(false);
    expect(formNeedsGuardian(form({ dateOfBirth: '1940-01-01', lacksCapacity: true }), today)).toBe(true);
    expect(formNeedsGuardian(form({ mode: 'unknown', age: '10' }), today)).toBe(false);
  });

  it('sends the guardian with the registration, using the mobile above when none is given', () => {
    expect(guardianFrom(kid(), today)).toBeUndefined();                     // no name: guardian not here
    expect(guardianFrom(kid({ guardianName: ' Rekha Bhuyar ', consent: 'SIGNED_FORM', idChecked: true }), today)).toEqual({
      name: 'Rekha Bhuyar', phone: '9800100001', relation: 'MOTHER', guardian: true, consentMethod: 'SIGNED_FORM', identityChecked: true });
    expect(guardianFrom(kid({ guardianName: 'Sunil', guardianKin: 'FATHER', guardianPhone: '9800200002' }), today))
      .toEqual({ name: 'Sunil', phone: '9800200002', relation: 'FATHER', guardian: true });
    expect(guardianFrom(form({ fullName: 'Adult', sex: 'MALE', dateOfBirth: '1980-01-01', guardianName: 'X' }), today)).toBeUndefined();
  });

  it('newborn: the mother becomes guardian with consent only when she is an adult', () => {
    const mother = { id: 'm1', fullName: 'Pooja Tidke', number: 'X', ageYears: 26, ageEstimated: false, newborn: false, unknown: false };
    expect(guardianFrom(form({ mode: 'newborn', mother }), today)).toBeUndefined();     // server links her without consent
    expect(guardianFrom(form({ mode: 'newborn', mother, consent: 'VERBAL_WITNESSED', idChecked: true }), today))
      .toEqual({ relatedPatientId: 'm1', relation: 'MOTHER', guardian: true, consentMethod: 'VERBAL_WITNESSED', identityChecked: true });
    expect(guardianFrom(form({ mode: 'newborn', mother: { ...mother, ageYears: 16 }, consent: 'SIGNED_FORM', idChecked: true }), today)).toBeUndefined();
  });

  it('checks capacity note, guardian mobile and the ID tick', () => {
    const adult = form({ fullName: 'Gangabai Raut', sex: 'FEMALE', onlyAge: true, age: '84' });
    expect(formError({ ...adult, lacksCapacity: true }, false)).toBe('errCapacityNote');
    expect(formError({ ...adult, lacksCapacity: true, capacityNote: 'dementia', guardianName: 'V', guardianPhone: '123' }, false)).toBe('errPhone');
    expect(formError({ ...adult, lacksCapacity: true, capacityNote: 'dementia', guardianName: 'V', consent: 'SIGNED_FORM' }, false)).toBe('errIdCheck');
    const p = toNewPatient({ ...adult, lacksCapacity: true, capacityNote: ' dementia ', guardianName: 'Vilas', guardianKin: 'CHILD' });
    expect(p).toMatchObject({ lacksCapacity: true, capacityNote: 'dementia', guardian: { name: 'Vilas', relation: 'CHILD', guardian: true } });
    expect(toUpdate({ ...adult, lacksCapacity: false, capacityNote: 'old' }, 2)).toMatchObject({ lacksCapacity: false, capacityNote: undefined });
  });

  it('translates the guardian errors', () => {
    expect(problemText(new ApiProblem(422, { code: 'guardian-must-be-adult' }), 'en')).toContain('adult');
    expect(problemText(new ApiProblem(422, { code: 'identity-not-checked' }), 'mr')).toContain('ओळखपत्र');
  });
});

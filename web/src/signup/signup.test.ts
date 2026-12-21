import { describe, expect, it } from 'vitest';
import { codeFrom } from './SignupPage';

// DEV-020: the short name suggested on the signup page is the one the server makes (Signup.codeFrom).
describe('codeFrom', () => {
  it('keeps small letters and digits, at most 14', () => expect(codeFrom('Shree Sai Clinic, Amravati')).toBe('shreesaiclinic'));
  it('drops leading digits', () => expect(codeFrom('24x7 Care')).toBe('x7care'));
  it('pads very short names', () => expect(codeFrom('A1')).toBe('clinica1'));
  it('drops accents and other scripts', () => expect(codeFrom('Dr. Mehtā Clinic')).toBe('drmehtaclinic'));
  it('a name in Devanagari only gives a usable start', () => expect(codeFrom('साई क्लिनिक')).toBe('clinic'));
});

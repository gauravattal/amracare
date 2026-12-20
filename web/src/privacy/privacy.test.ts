import { describe, expect, it } from 'vitest';
import { due, mobile, placeholders } from './privacy';

describe('privacy helpers', () => {
  it('says how soon a request is due', () => {
    expect(due(90, 'OPEN')).toEqual({ key: 'pvDueIn', n: 90, urgent: false });
    expect(due(10, 'OPEN')).toEqual({ key: 'pvDueIn', n: 10, urgent: true });
    expect(due(0, 'OPEN')).toEqual({ key: 'pvDueToday', n: 0, urgent: true });
    expect(due(-3, 'OPEN')).toEqual({ key: 'pvOverdue', n: 3, urgent: true });
    expect(due(-3, 'DONE').key).toBe('pvAnswered');
  });
  it('finds placeholders left in a notice', () => {
    expect(placeholders('Grievance officer: {officer}, {phone}; {officer} again; {other}')).toEqual(['{officer}', '{phone}']);
    expect(placeholders('All filled in.')).toEqual([]);
  });
  it('reads Indian mobile numbers', () => {
    expect(mobile('98220 00111')).toBe('+919822000111');
    expect(mobile('+91 98220-00111')).toBe('+919822000111');
    expect(mobile('09822000111')).toBe('+919822000111');
    expect(mobile('5822000111')).toBeNull();
    expect(mobile('12345')).toBeNull();
  });
});

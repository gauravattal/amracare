import { describe, expect, it } from 'vitest';
import { addDays, dutyText, hoursText, istTime, week, weekStart } from './roster';

describe('roster (DEV-077)', () => {
  it('shows the week from Monday', () => {
    expect(weekStart('2028-03-05')).toBe('2028-02-28');   // a Sunday
    expect(weekStart('2028-03-06')).toBe('2028-03-06');
    expect(week('2028-03-06')).toEqual(['2028-03-06', '2028-03-07', '2028-03-08', '2028-03-09', '2028-03-10', '2028-03-11', '2028-03-12']);
    expect(addDays('2028-02-28', 2)).toBe('2028-03-01');
  });
  it('words a night duty on its start date (EC-51)', () => {
    expect(istTime('2028-03-05T16:30:00Z')).toBe('22:00');
    expect(dutyText({ shiftCode: 'N', startsAt: '2028-03-05T16:30:00Z', endsAt: '2028-03-06T01:30:00Z', overnight: true }, 'en')).toBe('N 22:00–07:00 (next day)');
    expect(dutyText({ shiftCode: 'M', startsAt: '2028-03-06T01:30:00Z', endsAt: '2028-03-06T09:30:00Z', overnight: false }, 'en')).toBe('M 07:00–15:00');
    expect(hoursText(480, 'en')).toBe('8 h');
    expect(hoursText(450, 'en')).toBe('7 h 30 min');
  });
});

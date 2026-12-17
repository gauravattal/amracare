import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import { addDays, datesError, hhmm, hoursError, longDate, scheduleProblem, timeRange, todayIst, toTime, weekdayName } from './schedules';

describe('doctor schedule helpers (DEV-025)', () => {
  it("works out India's date and calendar days", () => {
    expect(todayIst(new Date('2026-12-17T20:00:00Z'))).toBe('2026-12-18');   // 01:30 in India
    expect(addDays('2026-12-31', 1)).toBe('2027-01-01');
    expect(addDays('2027-03-01', -1)).toBe('2027-02-28');
  });

  it('names days and dates in each language', () => {
    expect(weekdayName(1, 'en')).toBe('Monday');
    expect(weekdayName(7, 'en')).toBe('Sunday');
    expect(weekdayName(1, 'mr')).toBe('सोमवार');
    expect(longDate('2027-01-04', 'en')).toBe('Monday, 4 January 2027');
  });

  it('shows times and the night clinic past midnight (EC-16)', () => {
    expect(hhmm('10:00:00')).toBe('10:00');
    expect(hhmm('2027-01-04T21:30:00')).toBe('21:30');
    expect(timeRange('10:00:00', '13:00:00', 'en')).toBe('10:00–13:00');
    expect(timeRange('21:00:00', '01:00:00', 'en')).toBe('21:00–01:00 (next day)');
    expect(timeRange('2027-01-04T21:00:00', '2027-01-05T01:00:00', 'en', '2027-01-05', '2027-01-04')).toBe('21:00–01:00 (next day)');
    expect(toTime('09:30')).toBe('09:30:00');
  });

  it('checks the forms', () => {
    expect(hoursError({ start: '', end: '13:00', slotMinutes: '' })).toBe('errTimes');
    expect(hoursError({ start: '10:00', end: '10:00', slotMinutes: '' })).toBe('errSameTimes');
    expect(hoursError({ start: '21:00', end: '01:00', slotMinutes: '10' })).toBeNull();
    expect(hoursError({ start: '10:00', end: '13:00', slotMinutes: '2' })).toBe('errSlotMinutes');
    expect(datesError('2027-01-05', '2027-01-04')).toBe('errDates');
    expect(datesError('2027-01-04', '2027-01-04')).toBeNull();
  });

  it('translates schedule errors', () => {
    expect(scheduleProblem(new ApiProblem(422, { code: 'schedule-overlap' }), 'hi')).toContain('डॉक्टर');
    expect(scheduleProblem(new ApiProblem(422, { code: 'rule-ended', detail: 'Already ended.' }), 'en')).toBe('Already ended.');
  });
});

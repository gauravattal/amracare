import { describe, expect, it } from 'vitest';
import { istClock, istInstant, newPunchId, worked } from './attendance';

describe('attendance (DEV-078)', () => {
  it('reads India times both ways', () => {
    expect(istClock('2028-04-03T01:25:00Z')).toBe('06:55');
    expect(istInstant('2028-04-03T15:10')).toBe('2028-04-03T09:40:00.000Z');
    expect(istInstant('15:10')).toBeNull();
    expect(worked(495, 'en')).toBe('8 h 15 min');
    expect(newPunchId()).toMatch(/^pu[0-9a-f]{18}$/);
  });
});

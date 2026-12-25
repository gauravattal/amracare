import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import type { BedBoard } from '../api/generated/amracare';
import { admissionProblem, dayOfStay, freeBeds, istDate } from './admissions';

const bed = (code: string, status: string, active = true) => ({ id: code, wardId: 'w', code, bedClassId: 'c', bedClassName: 'General', dailyRate: '1500.00',
  status, boardState: status, active, version: 1 });
const board = { today: '2027-03-08', counts: { free: 0, occupied: 0, dischargeDue: 0, cleaning: 0, blocked: 0 }, wards: [
  { id: 'w', name: 'Male ward', kind: 'GENERAL', active: true, version: 1, beds: [bed('B1', 'FREE'), bed('B2', 'OCCUPIED'), bed('B3', 'CLEANING'), bed('B4', 'FREE', false)] },
  { id: 'x', name: 'Old ward', kind: 'GENERAL', active: false, version: 1, beds: [bed('O1', 'FREE')] },
] } as unknown as BedBoard;

describe('admissions', () => {
  it('offers only free, active beds in active wards', () => {
    expect(freeBeds(board, 'day')).toEqual([{ id: 'B1', ward: 'Male ward', label: 'B1 · General · ₹1500.00/day' }]);
    expect(freeBeds(null, 'day')).toEqual([]);
  });
  it('counts hospital days from the IST admission date', () => {
    expect(istDate('2027-03-07T19:00:00Z')).toBe('2027-03-08');   // 00:30 IST next day
    expect(dayOfStay('2027-03-08T03:35:00Z', '2027-03-08')).toBe(1);
    expect(dayOfStay('2027-03-08T03:35:00Z', '2027-03-10')).toBe(3);
  });
  it('uses the server sentence naming the bed, and our words otherwise', () => {
    expect(admissionProblem(new ApiProblem(422, { code: 'bed-taken', detail: 'Bed G1 was just given to another patient. Choose another bed.' }), 'en')).toContain('G1');
    expect(admissionProblem(new ApiProblem(422, { code: 'bed-taken', detail: 'Bed G1 …' }), 'mr')).not.toContain('Bed G1');
    expect(admissionProblem(new ApiProblem(422, { code: 'transfer-same-bed' }), 'en')).toMatch(/already in this bed/);
    expect(admissionProblem(new ApiProblem(400, { code: 'http-400' }), 'hi')).not.toBe('');
  });
});

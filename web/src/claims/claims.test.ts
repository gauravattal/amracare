import { describe, expect, it } from 'vitest';
import type { Claim } from '../api/generated/amracare';
import { actionsFor, deductionTotal, dueText, openQuery, rupees } from './claims';

const claim = (over: Partial<Claim>): Claim => ({
  admissionId: 'a', admissionNumber: 'IP-1', billId: 'b', billNumber: 'B-1', claimed: '4000.00', createdAt: '', createdBy: 'Bina',
  deducted: '0.00', documents: [], events: [], id: 'c', movedToPatient: '0.00', outstanding: '4000.00', patientId: 'p', patientName: 'Mohan',
  payerId: 'y', payerName: 'Star', settled: '0.00', status: 'SUBMITTED', tds: '0.00', writtenOff: '0.00', ...over,
});
const ev = (id: string, kind: Claim['events'][number]['kind'], closed = false) =>
  ({ id, kind, closed, deductions: [], occurredOn: '2027-10-03', recordedAt: '', recordedBy: 'Bina', seq: 1 });

describe('claim actions (DEV-073)', () => {
  it('offers the forms that fit the claim', () => {
    expect(actionsFor(claim({ status: 'TO_SUBMIT' }), false)).toEqual(['submit']);
    expect(actionsFor(claim({}), false)).toEqual(['query', 'settle', 'enhance', 'reject']);
    const q = claim({ status: 'QUERY', events: [ev('q1', 'QUERY')] });
    expect(openQuery(q)).toBe('q1');
    expect(actionsFor(q, false)[0]).toBe('answer');
    expect(actionsFor(claim({ status: 'PARTLY_SETTLED', outstanding: '600.00' }), false)).toEqual(['settle', 'query', 'toPatient', 'writeOff']);
    expect(actionsFor(claim({ status: 'PARTLY_SETTLED', outstanding: '0.00' }), false)).toEqual(['settle', 'query']);
    expect(actionsFor(claim({ status: 'REJECTED' }), false)).toEqual(['appeal', 'toPatient', 'writeOff']);
    expect(actionsFor(claim({ status: 'CLOSED' }), true)).toEqual([]);
  });
  it('a write-off waiting is decided only by someone who may write off, and stops more moves', () => {
    const w = claim({ status: 'PARTLY_SETTLED', outstanding: '300.00', writeOffWaiting: true, events: [ev('w1', 'WRITE_OFF_ASKED')] });
    expect(actionsFor(w, true)).toEqual(['decide', 'settle', 'query']);
    expect(actionsFor(w, false)).toEqual(['settle', 'query']);
    expect(actionsFor({ ...w, events: [ev('w1', 'WRITE_OFF_ASKED', true)] }, true)).toContain('writeOff');
  });
  it('reads typed rupees and totals deductions in paise', () => {
    expect(rupees('₹4,500')).toBe('4500');
    expect(rupees('350.50')).toBe('350.50');
    expect(rupees('0')).toBeNull();
    expect(rupees('0', true)).toBe('0');
    expect(rupees('12.345')).toBeNull();
    expect(deductionTotal([{ amount: '100' }, { amount: '400.50' }])).toBe(50050);
    expect(deductionTotal([{ amount: 'x' }])).toBeNull();
  });
  it('words a deadline', () => {
    expect(dueText(3, 'en')).toBe('Due in 3 days');
    expect(dueText(0, 'en')).toBe('Due today');
    expect(dueText(-2, 'en')).toBe('2 days late');
  });
});

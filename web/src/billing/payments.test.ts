import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import type { Account, Payment } from '../api/generated/amracare';
import { amountOk, canCollect, canRefund, changeDue, paymentProblem } from './payments';

const acc = (o: Partial<Account>): Account => ({ billId: 'b', billStatus: 'FINAL', payable: '370.00', paid: '0.00', due: '370.00', toRefund: '0.00', payments: [], refunds: [], ...o });
const waiting = { id: 'p', method: 'UPI', amount: '370.00', status: 'PENDING', createdAt: '', createdName: 'Rita' } as Payment;

describe('payments at the counter', () => {
  it('works out change in exact paise', () => {
    expect(changeDue('370', '500')).toBe('130.00');
    expect(changeDue('369.50', '370')).toBe('0.50');
    expect(changeDue('370', '370.00')).toBe('0.00');
    expect(changeDue('370', '300')).toBeNull();
    expect(changeDue('370', 'abc')).toBeNull();
  });
  it('allows amounts from one paisa up to what is due', () => {
    expect(amountOk('370', '370.00')).toBe(true);
    expect(amountOk('0.01', '370.00')).toBe(true);
    expect(amountOk('370.01', '370.00')).toBe(false);
    expect(amountOk('0', '370.00')).toBe(false);
    expect(amountOk('1.234', '370.00')).toBe(false);
  });
  it('takes nothing else while a UPI payment waits (EC-37)', () => {
    expect(canCollect(acc({}))).toBe(true);
    expect(canCollect(acc({ pendingUpi: waiting }))).toBe(false);
    expect(canCollect(acc({ due: '0.00' }))).toBe(false);
    expect(canCollect(acc({ billStatus: 'CANCELLED' }))).toBe(false);
    expect(canRefund(acc({ toRefund: '20.00' }))).toBe(true);
    expect(canRefund(acc({ toRefund: '20.00', pendingUpi: waiting }))).toBe(false);
  });
  it('explains refusals in the chosen language', () => {
    expect(paymentProblem(new ApiProblem(422, { code: 'upi-pending' }), 'en')).toMatch(/UPI/);
    expect(paymentProblem(new ApiProblem(422, { code: 'more-than-due' }), 'mr')).toMatch(/[\u0900-\u097F]/);
    expect(paymentProblem(new ApiProblem(403, { code: 'forbidden' }), 'hi')).toMatch(/[\u0900-\u097F]/);
  });
  it('explains DEV-042 refusals', () => {
    expect(paymentProblem(new ApiProblem(422, { code: 'refund-needs-transfer' }), 'en')).toMatch(/bank transfer/);
    expect(paymentProblem(new ApiProblem(422, { code: 'approver-same-person' }), 'en')).toMatch(/Someone else/);
    for (const code of ['credit-too-big', 'credit-note-decided', 'refund-not-approved', 'no-balance', 'more-than-balance', 'nothing-to-settle'])
      expect(paymentProblem(new ApiProblem(422, { code }), 'hi')).toMatch(/[\u0900-\u097F]/);
  });
});

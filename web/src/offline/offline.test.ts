import { describe, expect, it } from 'vitest';
import { billMessage, changes, documentNumber, expired, financialYear, KEEP_MS, line, toPaise, totals, whatsappLink } from './offline';

describe('offline counter rules (DEV-043)', () => {
  it('numbers like the server: prefix, financial year, six digits', () => {
    expect(financialYear(new Date('2027-03-31T18:00:00Z'))).toBe('2627');   // 23:30 IST on 31 March
    expect(financialYear(new Date('2027-03-31T18:31:00Z'))).toBe('2728');   // already 1 April in India
    expect(documentNumber('B07', '2627', 1)).toBe('B07/2627/000001');
  });
  it('splits GST and rounds exactly as the server does', () => {
    expect(line(7000, 18)).toEqual({ amount: 7000, taxable: 5932, cgst: 534, sgst: 534, rate: 18 });
    expect(line(6947, 18)).toEqual({ amount: 6947, taxable: 5887, cgst: 530, sgst: 530, rate: 18 });
    expect(line(10500, 12)).toEqual({ amount: 10500, taxable: 9375, cgst: 563, sgst: 562, rate: 12 });
    expect(line(30000, 0).taxable).toBe(30000);
    const t = totals([line(10500, 12), line(6947, 18)]);
    expect([t.total, t.roundOff, t.payable]).toEqual([17447, -47, 17400]);
    expect(totals([line(30000, 0), line(7000, 18)]).byRate.map((r) => r.rate)).toEqual([0, 18]);
  });
  it('reads rupees without floating point', () => {
    expect(toPaise('370')).toBe(37000);
    expect(toPaise('0.5')).toBe(50);
    expect(toPaise('1.234')).toBeNull();
  });
  it('records only what changed, with what it was (EC-57)', () => {
    expect(changes({ fullName: 'Asha', phone: '9822012345', locality: 'Camp' }, { fullName: 'Asha', phone: '9822099999', locality: ' Camp ' }))
      .toEqual({ phone: { from: '9822012345', to: '9822099999' } });
  });
  it('forgets reference data after 72 hours (EC-58)', () => {
    expect(expired(0, KEEP_MS)).toBe(false);
    expect(expired(0, KEEP_MS + 1)).toBe(true);
  });
  it('offers a WhatsApp copy when the printer is off (EC-59)', () => {
    const m = billMessage('AmraCare Hospital', 'B07/2627/000001', 'Asha Patil', 37000, 37000, 'R07/2627/000001');
    expect(m).toContain('Bill B07/2627/000001 for Asha Patil');
    expect(whatsappLink('98220 12345', m)).toMatch(/^https:\/\/wa\.me\/919822012345\?text=/);
    expect(whatsappLink(undefined, 'x')).toBe('https://wa.me/?text=x');
  });
});

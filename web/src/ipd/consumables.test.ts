import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import type { IpdChargeLine, Location } from '../api/generated/amracare';
import { bedsideLocations, consumableProblem, scans } from './consumables';

const line = (p: Partial<IpdChargeLine>) => ({ id: 'x', groupId: 'g1', kind: 'CONSUMABLE', description: 'Gloves', amount: '0.00', gstRate: '12',
  chargedAt: '2027-03-08T04:30:00Z', chargedBy: 'Nisha', qtyUnits: 1, canUndo: true, ...p }) as IpdChargeLine;

describe('bedside consumables', () => {
  it('shows one row per scan, adding its batches, newest first', () => {
    const rows = scans([
      line({ id: 'a', qtyUnits: 3, amount: '15.00', batchNo: 'B1' }),
      line({ id: 'b', qtyUnits: 2, amount: '12.00', batchNo: 'B2' }),
      line({ id: 'c', groupId: 'g2', description: 'Syringe 5 ml', qtyUnits: 1, amount: '8.50', chargedAt: '2027-03-08T05:00:00Z', batchNo: 'S1' }),
    ]);
    expect(rows.map((r) => [r.description, r.units, r.amount, r.batches.join('+')])).toEqual([['Syringe 5 ml', 1, '8.50', 'S1'], ['Gloves', 5, '27.00', 'B1+B2']]);
    expect(rows[1].undo).toBe(true);
  });
  it('marks an undone scan and its undo row', () => {
    const rows = scans([
      line({ id: 'a', qtyUnits: 2, amount: '10.00', reversed: true, canUndo: false }),
      line({ id: 'r', groupId: 'g9', qtyUnits: -2, amount: '-10.00', reverses: 'a', reason: 'Wrong bed', chargedAt: '2027-03-08T06:00:00Z', canUndo: false }),
    ]);
    expect(rows[0]).toMatchObject({ reversal: true, units: -2, amount: '-10.00', reason: 'Wrong bed' });
    expect(rows[1]).toMatchObject({ undone: true, undo: false });
  });
  it('offers ward stores first and leaves out quarantine and switched-off ones', () => {
    const l = (name: string, kind: string, active = true) => ({ id: name, name, kind, active, facilityId: 'f', version: 1 }) as Location;
    expect(bedsideLocations([l('Main store', 'STORE'), l('Quarantine', 'QUARANTINE'), l('Ward 2', 'WARD'), l('Old ward', 'WARD', false), l('Counter', 'DISPENSARY')])
      .map((x) => x.name)).toEqual(['Ward 2', 'Counter', 'Main store']);
  });
  it('says what was refused', () => {
    expect(consumableProblem(new ApiProblem(422, { code: 'stock-insufficient', detail: 'Only 2 left here.' }), 'en')).toBe('Only 2 left here.');
    expect(consumableProblem(new ApiProblem(422, { code: 'consumable-only' }), 'en')).toMatch(/medicine order/);
    expect(consumableProblem(new ApiProblem(422, { code: 'stock-insufficient', detail: 'Only 2 left here.' }), 'hi')).not.toContain('Only');
    expect(consumableProblem(new ApiProblem(403, {}), 'en')).toBeTruthy();
  });
});

describe('bed days on the chart (DEV-056)', () => {
  it('lists each charged day once, latest posting only, and totals consumables apart', async () => {
    const { bedDays, consumablesTotal } = await import('./consumables');
    const lines = [
      line({ id: 'b1', groupId: 'x1', kind: 'BED', description: 'Bed day 1', amount: '1500.00', bedDay: 1, canUndo: false }),
      line({ id: 'b2', groupId: 'x2', kind: 'BED', description: 'Bed day 2', amount: '1500.00', bedDay: 2, reversed: true, canUndo: false }),
      line({ id: 'r2', groupId: 'x3', kind: 'BED', description: 'Bed day 2', amount: '-1500.00', qtyUnits: -1, bedDay: 2, reverses: 'b2', reason: 'Bed changed', canUndo: false }),
      line({ id: 'b2b', groupId: 'x3', kind: 'BED', description: 'Bed day 2 · ICU', amount: '6000.00', bedDay: 2, canUndo: false }),
      line({ id: 'c1', amount: '27.00' }),
    ];
    expect(bedDays(lines).map((l) => l.description)).toEqual(['Bed day 1', 'Bed day 2 · ICU']);
    expect(consumablesTotal(lines)).toBe('27.00');
  });
});

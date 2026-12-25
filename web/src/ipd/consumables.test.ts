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

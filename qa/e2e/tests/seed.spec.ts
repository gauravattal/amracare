// The synthetic data the environment was seeded with (DEV-017 / QA-002).
import { expect, test } from '@playwright/test';
import { seed } from './env';

test('a realistic made-up hospital with 5000 patients', () => {
  const s = seed();
  expect(s.people).toHaveLength(5000);
  expect(s.branches).toHaveLength(2);
  expect(s.staffLogins).toEqual(['demo.reception', 'demo.doctor', 'demo.nurse', 'demo.pharmacist', 'demo.billing', 'demo.admin', 'demo.owner', 'demo.platform-ops']);
  const perPhone = new Map<string, number>();
  for (const p of s.people) if (p.phone) perPhone.set(p.phone, (perPhone.get(p.phone) ?? 0) + 1);
  expect([...perPhone.values()].filter((n) => n > 1).length).toBeGreaterThan(500);       // families sharing a phone
  expect(s.people.filter((p) => p.minor).length).toBeGreaterThan(800);
  expect(s.people.some((p) => p.unknown)).toBe(true);
  expect(s.people.filter((p) => p.script === 'DEVANAGARI').length).toBeGreaterThan(1000);
  expect(s.people.every((p) => !p.phone || p.phone.startsWith('+9170000'))).toBe(true);    // made-up numbers only
});

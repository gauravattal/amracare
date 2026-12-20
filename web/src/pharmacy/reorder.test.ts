import { describe, expect, it } from 'vitest';
import { indianDate, reorderMessage, whatsAppLink } from './reorder';

const g = { lines: [
  { itemId: 'a', itemName: 'Amoxicillin 500 mg capsule', orderPacks: 3, orderPackName: 'Box' },
  { itemId: 'b', itemName: 'Paracetamol 650 mg tablet', orderPacks: 10, orderPackName: 'Strip' },
] } as Parameters<typeof reorderMessage>[0];

describe('the reorder message (DEV-039)', () => {
  it('lists the packs to order in the chosen language', () => {
    expect(reorderMessage(g, '20-12-2026', 'en')).toBe('Order (20-12-2026):\n1. Amoxicillin 500 mg capsule: 3 Box\n2. Paracetamol 650 mg tablet: 10 Strip\nPlease confirm rates and delivery.');
    expect(reorderMessage(g, '20-12-2026', 'mr')).toMatch(/^मागणी \(20-12-2026\):/);
  });
  it('opens WhatsApp to the supplier when the number is a mobile, otherwise lets the user choose', () => {
    expect(whatsAppLink('9822012345', 'a b')).toBe('https://wa.me/919822012345?text=a%20b');
    expect(whatsAppLink(null, 'x')).toBe('https://wa.me/?text=x');
    expect(whatsAppLink('0721255555', 'x')).toBe('https://wa.me/?text=x');
    expect(indianDate(new Date('2026-12-20T05:00:00Z'))).toBe('20-12-2026');
  });
});

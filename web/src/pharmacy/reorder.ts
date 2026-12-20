// DEV-039 the reorder message a pharmacist sends a supplier, and the WhatsApp link that opens it ready to send.
// No React (tested in reorder.test.ts).
import type { ReorderGroup } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';

/** "Order (20-12-2026):\n1. Amoxicillin 500 mg capsule: 3 Box\n…\nPlease confirm rates and delivery." */
export function reorderMessage(g: Pick<ReorderGroup, 'lines'>, date: string, lang: Lang): string {
  const lines = g.lines.map((l, i) => `${i + 1}. ${l.itemName}: ${l.orderPacks} ${l.orderPackName}`);
  return [fill(t('roMsgHead', lang), { date }), ...lines, t('roMsgEnd', lang)].join('\n');
}

/** A wa.me link that opens WhatsApp with the message; to the supplier when we have an Indian mobile number. */
export function whatsAppLink(phone: string | null | undefined, text: string): string {
  const to = phone && /^[6-9]\d{9}$/.test(phone) ? `91${phone}` : '';
  return `https://wa.me/${to}?text=${encodeURIComponent(text)}`;
}

/** 20-12-2026, the way dates are written in India. */
export const indianDate = (d: Date): string =>
  d.toLocaleDateString('en-GB', { timeZone: 'Asia/Kolkata', day: '2-digit', month: '2-digit', year: 'numeric' }).replaceAll('/', '-');

import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import type { Appointment, WaitlistEntry } from '../api/generated/amracare';
import { activeFirst, appointmentProblem, appointmentState, fill, istTime } from './appointments';

const appt = (o: Partial<Appointment>): Appointment => ({ id: 'a', sessionKey: 'k', sessionDate: '2027-01-04', slotStart: '2027-01-04T10:00:00',
  slotMinutes: 10, doctorId: 'd', doctorName: 'Dr. X', facilityId: 'f', patientId: 'p', patientName: 'P', patientNumber: 'N', source: 'DESK',
  status: 'BOOKED', bookedAt: '2027-01-01T00:00:00Z', version: 0, ...o });
const wait = (id: string, status: WaitlistEntry['status'], position?: number): WaitlistEntry => ({ id, sessionKey: 'k', patientId: id,
  patientName: id, patientNumber: id, status, position, createdAt: '2027-01-01T00:00:00Z' });

describe('appointment helpers (DEV-026)', () => {
  it("shows offer times in India's time", () => expect(istTime('2027-01-04T04:20:00Z')).toBe('09:50'));

  it('EC-14: on time keeps the slot, late joins the walk-ins', () => {
    expect(appointmentState(appt({}))).toBe('statusBOOKED');
    expect(appointmentState(appt({ status: 'ARRIVED', arrivedOnTime: true }))).toBe('arrivedOnTime');
    expect(appointmentState(appt({ status: 'ARRIVED', arrivedOnTime: false }))).toBe('arrivedLate');
    expect(appointmentState(appt({ status: 'CANCELLED' }))).toBe('statusCANCELLED');
  });

  it('lists the waitlist in order, the finished ones last', () => {
    expect(activeFirst([wait('x', 'EXPIRED'), wait('b', 'WAITING', 2), wait('a', 'OFFERED', 1)]).map((w) => w.id)).toEqual(['a', 'b', 'x']);
  });

  it('fills placeholders and translates errors', () => {
    expect(fill('for {minutes} minutes', { minutes: 10 })).toBe('for 10 minutes');
    expect(appointmentProblem(new ApiProblem(422, { code: 'slot-taken' }), 'en')).toContain('Someone booked');
    expect(appointmentProblem(new ApiProblem(422, { code: 'slot-held' }), 'mr')).toContain('प्रतीक्षा');
  });
});

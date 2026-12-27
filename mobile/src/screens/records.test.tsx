// DEV-090: the record screens in the patient app: a visit with what the doctor signed, the prescription and a
// report to open; a bill paid by UPI.
import { fireEvent, render, screen } from '@testing-library/react-native';
import type { ReactNode } from 'react';
import { Linking } from 'react-native';
import * as api from '../api/generated/patient';
import { openDocument } from '../files';
import { SessionContext, type Session } from '../session';
import { BillScreen, RefillBox, VisitScreen, VisitsScreen } from './RecordScreens';

jest.mock('react-native-safe-area-context', () => {
  const { View } = jest.requireActual('react-native');
  return { SafeAreaView: View, SafeAreaProvider: ({ children }: { children: ReactNode }) => children };
});
jest.mock('../files', () => ({ openDocument: jest.fn(async () => {}) }));
jest.mock('../api/generated/patient', () => ({
  myVisits: jest.fn(), myVisit: jest.fn(), myBills: jest.fn(), myBill: jest.fn(), payMyBillByUpi: jest.fn(),
  myRefills: jest.fn(), askForRefill: jest.fn(), cancelMyRefill: jest.fn(),
}));
const m = api as jest.Mocked<typeof api>;
const ok = <T,>(data: T) => ({ status: 200, data, headers: new Headers() }) as never;

function session(): Session {
  return { state: { kind: 'starting' }, lang: 'en', setLang: jest.fn(), signIn: jest.fn(async () => {}), signOut: jest.fn(async () => {}),
    chooseProfile: jest.fn(async () => {}), pickAgain: jest.fn(), retry: jest.fn(async () => {}) } as Session;
}
const show = (ui: ReactNode) => render(<SessionContext.Provider value={session()}>{ui}</SessionContext.Provider>);
const kavita = { id: 'p1', name: 'Kavita Bobade', self: true };
const visit: api.AppVisit = { id: 'e1', hospital: 'Shree Sai Hospital', branch: 'Rajapeth', doctorName: 'Dr. Sneha Kale', at: '2027-03-09T05:00:00Z',
  diagnosis: 'Hypertension, stage 2', prescription: true, tests: 1 };

describe('visits', () => {
  it('lists visits, and only the ones with a prescription under Prescriptions', async () => {
    m.myVisits.mockResolvedValue(ok([visit, { ...visit, id: 'e2', diagnosis: 'Viral fever', prescription: false, tests: 0 }]));
    await show(<VisitsScreen profile={kavita} view="prescriptions" onBack={jest.fn()} />);
    expect(await screen.findByText('Hypertension, stage 2')).toBeOnTheScreen();
    expect(screen.queryByText('Viral fever')).toBeNull();
  });

  it('shows what the doctor signed, the medicines and a report, and opens the PDF', async () => {
    m.myVisit.mockResolvedValue(ok<api.AppVisitDetail>({
      visit,
      note: { complaint: 'Headache', diagnosis: 'Hypertension, stage 2', advice: 'Low salt diet', followUp: '2 weeks', signedAt: '2027-03-09T05:20:00Z', signedBy: 'Dr. Sneha Kale' },
      prescription: { id: 'rx1', version: 1, signedAt: '2027-03-09T05:20:00Z', doctor: 'Dr. Sneha Kale', pdfReady: true,
        medicines: [{ name: 'Amlodipine 5 mg tablet', dose: 1, doseUnit: 'tablet', frequency: 'OD', days: 30, timing: 'AFTER_FOOD' }] },
      tests: [{ id: 'i1', name: 'Complete blood count (CBC)', state: 'READY', resultId: 'r1', summary: 'Haemoglobin 10.2', abnormal: true, doctorComment: 'Start iron' },
        { id: 'i2', name: 'Lipid profile', state: 'WITH_DOCTOR' }],
      vitals: [{ at: '2027-03-09T05:00:00Z', systolic: 150, diastolic: 95, pulse: 88 }],
    }));
    await show(<VisitScreen profile={kavita} visitId="e1" onBack={jest.fn()} />);
    expect(await screen.findByText('Advice: Low salt diet')).toBeOnTheScreen();
    expect(screen.getByText('1 tablet · once a day · 30 days · after food')).toBeOnTheScreen();
    expect(screen.getByText('Result in; the doctor will see it first')).toBeOnTheScreen();
    expect(screen.getByText('Ready · outside the usual range')).toBeOnTheScreen();
    expect(screen.getByText('BP 150/95 · Pulse 88')).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: 'Open the prescription (PDF)' }));
    expect(openDocument).toHaveBeenCalledWith('/api/patient/records/p1/prescriptions/rx1/pdf', 'prescription.pdf', 'application/pdf');
    await fireEvent.press(screen.getByRole('button', { name: 'Open the report: Complete blood count (CBC)' }));
    expect(openDocument).toHaveBeenCalledWith('/api/patient/records/p1/lab-results/r1/file', 'report.pdf', 'application/pdf');
    expect(screen.queryByRole('button', { name: /Lipid profile/ })).toBeNull();
  });
});

describe('a bill', () => {
  const bill: api.AppBill = { id: 'b1', number: 'B/26-27/0042', status: 'FINAL', finalisedAt: '2027-03-09T06:00:00Z', where: 'Shree Sai Hospital, Rajapeth',
    payable: '300.00', credited: '0.00', paid: '100.00', due: '200.00', upiWaiting: false };
  it('pays what is due by UPI in the phone\'s UPI app', async () => {
    m.myBill.mockResolvedValueOnce(ok<api.AppBillDetail>({ bill, lines: [{ description: 'OPD consultation', qty: 1, amount: '300.00' }],
      payments: [{ receipt: 'R/26-27/0007', method: 'CASH', amount: '100.00', paidAt: '2027-03-09T06:01:00Z', status: 'PAID' }] }));
    m.myBill.mockResolvedValue(ok<api.AppBillDetail>({ bill: { ...bill, upiWaiting: true }, lines: [], payments: [] }));
    m.payMyBillByUpi.mockResolvedValue(ok({ paymentId: 'pay1', amount: '200.00', upiLink: 'upi://pay?pa=hospital@bank&am=200.00' }));
    const open = jest.spyOn(Linking, 'openURL').mockResolvedValue(undefined as never);
    await show(<BillScreen profile={kavita} billId="b1" onBack={jest.fn()} />);
    expect(await screen.findByText('Due ₹200.00')).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: 'Pay by UPI ₹200.00' }));
    expect(m.payMyBillByUpi).toHaveBeenCalledWith('p1', 'b1');
    expect(open).toHaveBeenCalledWith('upi://pay?pa=hospital@bank&am=200.00');
    expect(await screen.findByText('Finish the payment in your UPI app. The bill shows paid once the bank confirms.')).toBeOnTheScreen();
    expect(await screen.findByRole('button', { name: 'Check payment' })).toBeOnTheScreen();
    expect(screen.queryByRole('button', { name: /Pay by UPI/ })).toBeNull();
  });
});

describe('a refill (DEV-091)', () => {
  const step = (state: api.Refill['state'], at: string, text?: string) => ({ state, at, by: 'Dr. Sneha Kale', text });
  const refill = (state: api.Refill['state'], steps: api.RefillStep[]): api.Refill => ({ id: 'rf1', prescriptionId: 'rx1', version: 1, patientName: 'Kavita Bobade',
    hospital: 'Shree Sai Hospital', branch: 'Rajapeth', doctorName: 'Dr. Sneha Kale', prescribedAt: '2027-03-09T05:20:00Z', medicines: ['Amlodipine 5 mg tablet'],
    state, requestedAt: '2027-04-01T05:00:00Z', steps });
  it('asks for a refill, then follows it to ready', async () => {
    m.myRefills.mockResolvedValueOnce(ok([]));
    m.myRefills.mockResolvedValue(ok([refill('REQUESTED', [step('REQUESTED', '2027-04-01T05:00:00Z')])]));
    m.askForRefill.mockResolvedValue(ok(refill('REQUESTED', [])));
    await show(<RefillBox profile={kavita} prescriptionId="rx1" />);
    await fireEvent.press(await screen.findByRole('button', { name: 'Ask for a refill' }));
    expect(m.askForRefill).toHaveBeenCalledWith('p1', 'rx1', {});
    expect(await screen.findByText(/Asked; waiting for the doctor/)).toBeOnTheScreen();
    expect(screen.getByRole('button', { name: 'Cancel the refill' })).toBeOnTheScreen();
    expect(screen.queryByRole('button', { name: 'Ask for a refill' })).toBeNull();
  });
  it('shows why the doctor declined and lets the patient ask again', async () => {
    m.myRefills.mockResolvedValue(ok([refill('DECLINED', [step('REQUESTED', '2027-04-01T05:00:00Z'), step('DECLINED', '2027-04-01T07:00:00Z', 'BP needs checking first')])]));
    await show(<RefillBox profile={kavita} prescriptionId="rx1" />);
    expect(await screen.findByText('Doctor: BP needs checking first')).toBeOnTheScreen();
    expect(screen.getByRole('button', { name: 'Ask for a refill' })).toBeOnTheScreen();
  });
  it('says where to collect a ready refill', async () => {
    m.myRefills.mockResolvedValue(ok([refill('READY', [step('REQUESTED', '2027-04-01T05:00:00Z'), step('APPROVED', '2027-04-01T06:00:00Z'), step('READY', '2027-04-01T09:00:00Z')])]));
    await show(<RefillBox profile={kavita} prescriptionId="rx1" />);
    expect(await screen.findByText('At the pharmacy: Rajapeth')).toBeOnTheScreen();
    expect(screen.queryByRole('button', { name: 'Ask for a refill' })).toBeNull();
  });
});

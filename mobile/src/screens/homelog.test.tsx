// DEV-092: home BP and sugar in the patient app.
import { fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import type { ReactNode } from 'react';
import * as api from '../api/generated/patient';
import { SessionContext, type Session } from '../session';
import { HomeLogScreen } from './HomeLogScreen';

jest.mock('react-native-safe-area-context', () => {
  const { View } = jest.requireActual('react-native');
  return { SafeAreaView: View, SafeAreaProvider: ({ children }: { children: ReactNode }) => children };
});
jest.mock('../api/generated/patient', () => ({ myHomeReadings: jest.fn(), addHomeReading: jest.fn(), removeHomeReading: jest.fn() }));
const m = api as jest.Mocked<typeof api>;
const ok = <T,>(data: T) => ({ status: 200, data, headers: new Headers() }) as never;
const session = { state: { kind: 'starting' }, lang: 'en', setLang: jest.fn(), signIn: jest.fn(), signOut: jest.fn(), chooseProfile: jest.fn(),
  pickAgain: jest.fn(), retry: jest.fn() } as unknown as Session;
const show = () => render(<SessionContext.Provider value={session}><HomeLogScreen profile={{ id: 'p1', name: 'Vinod Kolhe', self: true }} onBack={jest.fn()} /></SessionContext.Provider>);
const high: api.HomeReading = { id: 'h1', kind: 'BP', systolic: 150, diastolic: 96, pulse: 80, measuredAt: '2029-06-14T03:00:00Z', level: 'HIGH' };

describe('home BP and sugar', () => {
  beforeEach(() => jest.clearAllMocks());
  it('saves a BP reading and lists it, marked when high', async () => {
    m.myHomeReadings.mockResolvedValueOnce(ok([])).mockResolvedValue(ok([high]));
    m.addHomeReading.mockResolvedValue(ok(high));
    await show();
    await fireEvent.changeText(screen.getByLabelText('Upper number (systolic)'), '150');
    await fireEvent.changeText(screen.getByLabelText('Lower number (diastolic)'), '96');
    await fireEvent.changeText(screen.getByLabelText('Pulse'), '80');
    await fireEvent.press(screen.getByRole('button', { name: 'Save reading' }));
    await waitFor(() => expect(m.addHomeReading).toHaveBeenCalledWith('p1', expect.objectContaining({ kind: 'BP', systolic: 150, diastolic: 96, pulse: 80 })));
    expect(await screen.findByText('BP 150/96 · Pulse 80 · higher than usual')).toBeOnTheScreen();
    expect(screen.getByText('Saved. Your doctor will see it.')).toBeOnTheScreen();
  });
  it('asks for the numbers first, and saves sugar with when it was measured', async () => {
    m.myHomeReadings.mockResolvedValue(ok([]));
    m.addHomeReading.mockResolvedValue(ok({ ...high, kind: 'SUGAR' }));
    await show();
    await fireEvent.press(screen.getByRole('button', { name: 'Save reading' }));
    expect(screen.getByText('Enter the numbers first.')).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: 'Sugar' }));
    await fireEvent.changeText(screen.getByLabelText('Sugar (mg/dL)'), '180');
    await fireEvent.press(screen.getByRole('button', { name: 'After a meal' }));
    await fireEvent.press(screen.getByRole('button', { name: 'Save reading' }));
    await waitFor(() => expect(m.addHomeReading).toHaveBeenCalledWith('p1', expect.objectContaining({ kind: 'SUGAR', glucoseMgDl: 180, glucoseWhen: 'AFTER_MEAL' })));
  });
  it('takes off a reading entered by mistake', async () => {
    m.myHomeReadings.mockResolvedValueOnce(ok([high])).mockResolvedValue(ok([]));
    m.removeHomeReading.mockResolvedValue(ok(undefined));
    await show();
    await fireEvent.press(await screen.findByRole('button', { name: 'Take off: BP 150/96 · Pulse 80' }));
    expect(m.removeHomeReading).toHaveBeenCalledWith('p1', 'h1');
    expect(await screen.findByText('No readings yet.')).toBeOnTheScreen();
  });
});

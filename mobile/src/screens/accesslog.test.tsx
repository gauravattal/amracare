// DEV-093 (EC-09): the patient sees who opened their record, with role, name and time.
import { render, screen } from '@testing-library/react-native';
import type { ReactNode } from 'react';
import * as api from '../api/generated/patient';
import { SessionContext, type Session } from '../session';
import { AccessLogScreen } from './AccessLogScreen';

jest.mock('react-native-safe-area-context', () => {
  const { View } = jest.requireActual('react-native');
  return { SafeAreaView: View, SafeAreaProvider: ({ children }: { children: ReactNode }) => children };
});
jest.mock('../api/generated/patient', () => ({ whoOpenedMyRecord: jest.fn() }));
const m = api as jest.Mocked<typeof api>;
const session = (lang: 'en' | 'mr') => ({ state: { kind: 'starting' }, lang, setLang: jest.fn(), signIn: jest.fn(), signOut: jest.fn(), chooseProfile: jest.fn(),
  pickAgain: jest.fn(), retry: jest.fn() }) as unknown as Session;
const show = (lang: 'en' | 'mr' = 'en') =>
  render(<SessionContext.Provider value={session(lang)}><AccessLogScreen profile={{ id: 'p1', name: 'Meena Bansod', self: true }} onBack={jest.fn()} /></SessionContext.Provider>);

describe('who opened my record', () => {
  it('lists each opening with name, role, what, branch and time', async () => {
    m.whoOpenedMyRecord.mockResolvedValue({ status: 200, data: [
      { at: '2027-03-09T05:20:00Z', name: 'Dr. Sneha Kale', roles: ['doctor'], branch: 'Rajapeth', what: 'vitals', times: 2 },
      { at: '2027-03-09T04:50:00Z', name: 'Rani Gawande', roles: ['reception'], branch: 'Rajapeth', what: 'details', times: 1 },
    ] } as never);
    await show();
    expect(await screen.findByText('Dr. Sneha Kale · Doctor')).toBeOnTheScreen();
    expect(screen.getByText('Your BP, pulse and other readings (2 times)')).toBeOnTheScreen();
    expect(screen.getByText('Rani Gawande · Reception')).toBeOnTheScreen();
    expect(screen.getAllByText(/9 Mar 2027.* · Rajapeth/)).toHaveLength(2);
  });
  it('says so when nobody has opened it, in Marathi', async () => {
    m.whoOpenedMyRecord.mockResolvedValue({ status: 200, data: [] } as never);
    await show('mr');
    expect(await screen.findByText('गेल्या 12 महिन्यांत ही नोंद कोणीही उघडलेली नाही.')).toBeOnTheScreen();
  });
});

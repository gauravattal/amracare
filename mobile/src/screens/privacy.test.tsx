// DEV-045: the patient app's privacy screen.
import { fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import type { ReactNode } from 'react';
import * as api from '../api/generated/patient';
import { SessionContext, type Session } from '../session';
import { PrivacyScreen } from './PrivacyScreen';

jest.mock('react-native-safe-area-context', () => {
  const { View } = jest.requireActual('react-native');
  return { SafeAreaView: View, SafeAreaProvider: ({ children }: { children: ReactNode }) => children };
});

const record = (messages: string, requests: api.DataRequest[] = []): api.AppPrivacy => ({
  notice: 'गोपनीयता सूचना: Shree Sai Hospital',
  privacy: {
    patientId: 'p1', patientName: 'Sunita Patil', hospital: 'Shree Sai Hospital', noticeVersion: 2, noticeGiven: true, restricted: false,
    consents: [{ purpose: 'CARE', state: 'GIVEN' }, { purpose: 'MESSAGES', state: messages }, { purpose: 'OFFERS', state: 'NONE' }],
    history: [], requests, officerName: 'Dr. Kavita Joshi', officerPhone: '+919822000111', officerEmail: 'privacy@sai.example',
  } as api.PatientPrivacy,
});

jest.mock('../api/generated/patient', () => ({
  getMyPrivacy: jest.fn(),
  changeMyConsent: jest.fn(),
  newMyDataRequest: jest.fn(),
  askToDeleteMyLogin: jest.fn(),
}));
const m = api as jest.Mocked<typeof api>;

const session = { state: { kind: 'signedIn' }, lang: 'en', setLang: jest.fn(), signIn: jest.fn(), signOut: jest.fn(), chooseProfile: jest.fn(),
  pickAgain: jest.fn(), retry: jest.fn() } as unknown as Session;
const show = () => render(<SessionContext.Provider value={session}><PrivacyScreen onBack={jest.fn()} /></SessionContext.Provider>);

describe('privacy screen', () => {
  beforeEach(() => jest.clearAllMocks());

  it('shows the notice and stops messages as easily as they were allowed', async () => {
    m.getMyPrivacy.mockResolvedValue({ status: 200, data: [record('DEFAULT')] } as never);
    m.changeMyConsent.mockResolvedValue({ status: 200, data: record('WITHDRAWN') } as never);
    await show();
    expect(await screen.findByText('Sunita Patil · Shree Sai Hospital')).toBeTruthy();
    await fireEvent.press(screen.getByRole('button', { name: 'Read the privacy notice' }));
    expect(screen.getByText('गोपनीयता सूचना: Shree Sai Hospital')).toBeTruthy();
    expect(screen.getByText('Appointment, token and report messages: on')).toBeTruthy();
    await fireEvent.press(screen.getByRole('button', { name: 'Stop these messages' }));
    await waitFor(() => expect(m.changeMyConsent).toHaveBeenCalledWith('p1', { purpose: 'MESSAGES', action: 'WITHDRAWN' }));
    expect(await screen.findByText('Appointment, token and report messages: off')).toBeTruthy();
    expect(screen.getByText('Done. Nothing more will be sent for this.')).toBeTruthy();
    expect(screen.getByText(/Grievance officer: Dr. Kavita Joshi/)).toBeTruthy();
  });

  it('sends a request and shows when it is due', async () => {
    const open = { id: 'r1', kind: 'ERASURE', status: 'OPEN', dueOn: '2027-08-30' } as api.DataRequest;
    m.getMyPrivacy.mockResolvedValueOnce({ status: 200, data: [record('DEFAULT')] } as never)
      .mockResolvedValueOnce({ status: 200, data: [record('DEFAULT', [open])] } as never);
    m.newMyDataRequest.mockResolvedValue({ status: 200, data: open } as never);
    await show();
    await fireEvent.press(await screen.findByRole('button', { name: 'Erase my data' }));
    await fireEvent.press(screen.getByRole('button', { name: 'Send to the hospital' }));
    expect(await screen.findByText('Choose what you ask for and write a few words.')).toBeTruthy();
    await fireEvent.changeText(screen.getByLabelText('Write what you need'), 'Please erase my data');
    await fireEvent.press(screen.getByRole('button', { name: 'Send to the hospital' }));
    await waitFor(() => expect(m.newMyDataRequest).toHaveBeenCalledWith('p1', { kind: 'ERASURE', details: 'Please erase my data' }));
    expect(await screen.findByText('Erase my data: Waiting for an answer, due by 2027-08-30')).toBeTruthy();
  });

  it('asks for the AmraCare login to be deleted after a second tap, then signs out (DEV-090)', async () => {
    m.getMyPrivacy.mockResolvedValue({ status: 200, data: [record('DEFAULT')] } as never);
    m.askToDeleteMyLogin.mockResolvedValue({ status: 200, data: { requestedAt: '2027-03-09T06:00:00Z' } } as never);
    await show();
    await screen.findByText('Sunita Patil · Shree Sai Hospital');
    await fireEvent.press(screen.getByRole('button', { name: 'Delete my AmraCare login' }));
    expect(m.askToDeleteMyLogin).not.toHaveBeenCalled();
    expect(screen.getByText('Are you sure? You will be signed out now.')).toBeTruthy();
    await fireEvent.press(screen.getByRole('button', { name: 'Yes, delete my login' }));
    await waitFor(() => expect(session.signOut).toHaveBeenCalledWith('loginDeletionAsked'));
    expect(m.askToDeleteMyLogin).toHaveBeenCalled();
  });
});

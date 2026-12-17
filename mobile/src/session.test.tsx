import { act, render, screen, waitFor } from '@testing-library/react-native';
import { Text } from 'react-native';
import * as SecureStore from 'expo-secure-store';
import { ApiProblem } from './api/client';
import * as api from './api/generated/patient';
import * as auth from './auth';
import { SessionProvider, useSession, type Session } from './session';
import { KEYS } from './storage';

jest.mock('./auth', () => ({
  restore: jest.fn(), signIn: jest.fn(), signOut: jest.fn(async () => {}), accessToken: jest.fn(async () => 'tok'),
  isRefused: jest.fn(() => false),
}));
jest.mock('./api/generated/patient', () => ({
  getPatientMe: jest.fn(),
  registerPatientDevice: jest.fn(async () => ({ status: 204 })),
  unregisterPatientDevice: jest.fn(async () => ({ status: 204 })),
}));

const A = auth as jest.Mocked<typeof auth>;
const me = (profiles: api.Profile[]) => ({ status: 200, data: { userId: 'u1', phone: '+919800000002', profiles }, headers: new Headers() });
const self = { id: 'u1', name: 'Sunita', self: true }, kid = { id: 'p2', name: 'Aarav', self: false };

let session: Session;
function Probe() {
  session = useSession();
  const s = session.state;
  return <Text testID="state">{s.kind === 'ready' ? `ready:${s.profile?.id ?? 'pick'}` : s.kind === 'signedOut' ? `signedOut:${s.notice ?? ''}` : s.kind}</Text>;
}
const start = () => render(<SessionProvider><Probe /></SessionProvider>);
const stateIs = (v: string) => waitFor(() => expect(screen.getByTestId('state')).toHaveTextContent(v));

beforeEach(() => jest.clearAllMocks());

describe('session', () => {
  it('a saved login with one person goes straight to that person', async () => {
    A.restore.mockResolvedValue('signedIn');
    (api.getPatientMe as jest.Mock).mockResolvedValue(me([self]));
    await start();
    await stateIs('ready:u1');
  });
  it('several people: the picker, then the choice is remembered', async () => {
    A.restore.mockResolvedValue('signedIn');
    (api.getPatientMe as jest.Mock).mockResolvedValue(me([self, kid]));
    await start();
    await stateIs('ready:pick');
    await act(async () => { await session.chooseProfile('p2'); });
    await stateIs('ready:p2');
    expect(await SecureStore.getItemAsync(KEYS.profile('u1'))).toBe('p2');
    await act(async () => session.pickAgain());
    await stateIs('ready:pick');
  });
  it('the server refusing the token signs out with a reason', async () => {
    A.restore.mockResolvedValue('signedIn');
    (api.getPatientMe as jest.Mock).mockRejectedValue(new ApiProblem(401, { code: 'sign-in-again' }));
    await start();
    await stateIs('signedOut:sessionEnded');
    expect(A.signOut).toHaveBeenCalled();
  });
  it('no network: offline, then retry works', async () => {
    A.restore.mockResolvedValueOnce('offline').mockResolvedValueOnce('signedIn');
    (api.getPatientMe as jest.Mock).mockResolvedValue(me([self]));
    await start();
    await stateIs('offline');
    await act(async () => { await session.retry(); });
    await stateIs('ready:u1');
  });
  it('sign in passes the chosen language; a cancelled login says so', async () => {
    A.restore.mockResolvedValue('signedOut');
    await start();
    await stateIs('signedOut:');
    await act(async () => session.setLang('hi'));
    A.signIn.mockResolvedValueOnce('cancelled');
    await act(async () => { await session.signIn(); });
    expect(A.signIn).toHaveBeenCalledWith('hi');
    await stateIs('signedOut:signInCancelled');
    expect(await SecureStore.getItemAsync(KEYS.lang)).toBe('hi');
  });
  it('remembers the language between starts', async () => {
    await SecureStore.setItemAsync(KEYS.lang, 'mr');
    A.restore.mockResolvedValue('signedOut');
    await start();
    await waitFor(() => expect(session.lang).toBe('mr'));
  });
  it('DEV-026A: signing in registers the phone for messages; signing out stops them first', async () => {
    A.restore.mockResolvedValue('signedIn');
    (api.getPatientMe as jest.Mock).mockResolvedValue(me([self]));
    await start();
    await stateIs('ready:u1');
    await waitFor(() => expect(api.registerPatientDevice).toHaveBeenCalled());
    await act(async () => { await session.signOut(); });
    expect(api.unregisterPatientDevice).toHaveBeenCalledWith({ pushToken: 'ExponentPushToken[test-phone]' });
    expect((api.unregisterPatientDevice as jest.Mock).mock.invocationCallOrder[0])
      .toBeLessThan(A.signOut.mock.invocationCallOrder[0]);     // while the access token still works
    await stateIs('signedOut:');
  });
});

import { fireEvent, render, screen } from '@testing-library/react-native';
import type { ReactNode } from 'react';
import type { Profile } from '../api/generated/patient';
import { SessionContext, type Session, type SessionState } from '../session';
import * as api from '../api/generated/patient';
import { HomeScreen } from './HomeScreen';
import { firstLink, MessagesScreen } from './MessagesScreen';
import { OfflineScreen } from './OfflineScreen';
import { ProfilesScreen } from './ProfilesScreen';
import { SignInScreen } from './SignInScreen';

jest.mock('react-native-safe-area-context', () => {
  const { View } = jest.requireActual('react-native');
  return { SafeAreaView: View, SafeAreaProvider: ({ children }: { children: ReactNode }) => children };
});

jest.mock('../api/generated/patient', () => ({
  getPatientMessages: jest.fn(async () => ({ status: 200, data: { messages: [], unread: 0 } })),
  markPatientMessageRead: jest.fn(async () => ({ status: 200, data: { marked: 1 } })),
  markAllPatientMessagesRead: jest.fn(async () => ({ status: 200, data: { marked: 1 } })),
}));
const inbox = (messages: api.Message[]) => ({ status: 200, data: { messages, unread: messages.filter((m) => !m.readAt).length } });
const msg = (id: string, read: boolean): api.Message => ({
  id, hospital: 'Shree Sai Hospital', body: `Your token is ${id}.`, templateCode: 'opd.token_issued',
  createdAt: '2026-12-17T04:30:00Z', readAt: read ? '2026-12-17T05:00:00Z' : undefined,
});

function session(state: SessionState, over: Partial<Session> = {}): Session {
  return {
    state, lang: 'en', setLang: jest.fn(), signIn: jest.fn(async () => {}), signOut: jest.fn(async () => {}),
    chooseProfile: jest.fn(async () => {}), pickAgain: jest.fn(), retry: jest.fn(async () => {}), ...over,
  };
}
const show = (s: Session, ui: ReactNode) => render(<SessionContext.Provider value={s}>{ui}</SessionContext.Provider>);

const self = { id: 'u1', name: 'Sunita Patil', self: true };
const kid = { id: 'p2', name: 'Aarav Patil', self: false };
const me = (profiles: Profile[] = [self]) => ({ userId: 'u1', phone: '+919800000002', name: 'Sunita Patil', profiles });

describe('sign-in screen', () => {
  it('signs in with one button and offers the three languages', async () => {
    const s = session({ kind: 'signedOut' });
    await show(s, <SignInScreen />);
    await fireEvent.press(screen.getByRole('button', { name: 'Sign in with mobile number' }));
    expect(s.signIn).toHaveBeenCalled();
    expect(screen.getByRole('radio', { name: 'English', checked: true })).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('radio', { name: 'मराठी' }));
    expect(s.setLang).toHaveBeenCalledWith('mr');
    expect(screen.getByRole('radio', { name: 'हिंदी' })).toBeOnTheScreen();
  });
  it('shows why the user is signed out', async () => {
    await show(session({ kind: 'signedOut', notice: 'sessionEnded' }), <SignInScreen />);
    expect(screen.getByRole('alert')).toHaveTextContent('You were signed out. Please sign in again.');
  });
  it('shows progress instead of the button while signing in', async () => {
    await show(session({ kind: 'busy' }), <SignInScreen />);
    expect(screen.queryByRole('button', { name: 'Sign in with mobile number' })).toBeNull();
    expect(screen.getByRole('progressbar', { name: 'Signing you in…' })).toBeOnTheScreen();
  });
  it('is fully in Marathi when Marathi is chosen', async () => {
    await show(session({ kind: 'signedOut' }, { lang: 'mr' }), <SignInScreen />);
    expect(screen.getByRole('header')).toHaveTextContent('तुमच्या आरोग्य नोंदी');
    expect(screen.getByRole('button', { name: 'मोबाइल नंबरने साइन इन करा' })).toBeOnTheScreen();
  });
});

describe('profile picker', () => {
  it('lists the account holder first and opens the chosen person', async () => {
    const s = session({ kind: 'ready', me: me([kid, self]), profile: null });
    await show(s, <ProfilesScreen me={me([kid, self])} />);
    const people = screen.getAllByRole('button').filter((b) => b.props.accessibilityLabel !== 'Sign out');
    expect(people.map((b) => b.props.accessibilityLabel)).toEqual(['Sunita Patil, You', 'Aarav Patil']);
    await fireEvent.press(screen.getByRole('button', { name: 'Aarav Patil' }));
    expect(s.chooseProfile).toHaveBeenCalledWith('p2');
  });
  it('EC-01: family records from hospitals show the hospital and patient number (DEV-022)', async () => {
    const wife = { id: 'p-2', name: 'Vandana Gulhane', self: false, hospital: 'Shree Sai Hospital', number: 'SSH1/2627/000012' };
    const son = { id: 'p-3', name: 'Aarav Gulhane', self: false, hospital: 'Shree Sai Hospital', number: 'SSH1/2627/000013' };
    const s = session({ kind: 'ready', me: me([wife, son]), profile: null });
    await show(s, <ProfilesScreen me={me([wife, son])} />);
    expect(screen.getByText('Shree Sai Hospital · SSH1/2627/000012')).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: 'Aarav Gulhane, Shree Sai Hospital · SSH1/2627/000013' }));
    expect(s.chooseProfile).toHaveBeenCalledWith('p-3');
  });
  it('EC-07: a child reached as guardian says so (DEV-023)', async () => {
    const kid = { id: 'p-3', name: 'Aarav Gulhane', self: false, hospital: 'Shree Sai Hospital', number: 'SSH1/2627/000013', access: 'GUARDIAN' as const };
    const dad = { id: 'p-1', name: 'Prakash Gulhane', self: false, hospital: 'Shree Sai Hospital', number: 'SSH1/2627/000011', access: 'SELF' as const };
    const s = session({ kind: 'ready', me: me([dad, kid]), profile: null });
    await show(s, <ProfilesScreen me={me([dad, kid])} />);
    expect(screen.getByRole('button', { name: 'Aarav Gulhane, You are the guardian, Shree Sai Hospital · SSH1/2627/000013' })).toBeOnTheScreen();
    expect(screen.getAllByText('You are the guardian')).toHaveLength(1);
  });
  it('a profile without a name still shows', async () => {
    const nameless = { id: 'u1', self: true };
    await show(session({ kind: 'ready', me: me([nameless]), profile: null }), <ProfilesScreen me={me([nameless])} />);
    expect(screen.getByRole('button', { name: 'Name not added yet, You' })).toBeOnTheScreen();
  });
});

describe('home', () => {
  it('greets the person, shows the number the Indian way and the coming sections', async () => {
    await show(session({ kind: 'ready', me: me(), profile: self }), <HomeScreen me={me()} profile={self} />);
    expect(screen.getByRole('header')).toHaveTextContent('Hello, Sunita Patil');
    expect(screen.getByText('Signed in with +91 98000 00002')).toBeOnTheScreen();
    expect(screen.getByRole('button', { name: 'Prescriptions, Medicines and the PDF' })).toBeOnTheScreen();
    expect(screen.queryByRole('button', { name: /Switch person/ })).toBeNull(); // only one person
  });
  it('can switch person when the number has several, and sign out', async () => {
    const s = session({ kind: 'ready', me: me([self, kid]), profile: kid });
    await show(s, <HomeScreen me={me([self, kid])} profile={kid} />);
    await fireEvent.press(screen.getByRole('button', { name: 'Switch person (Aarav Patil)' }));
    expect(s.pickAgain).toHaveBeenCalled();
    await fireEvent.press(screen.getByRole('button', { name: 'Sign out' }));
    expect(s.signOut).toHaveBeenCalled();
  });
});

describe('offline', () => {
  it('offers a retry', async () => {
    const s = session({ kind: 'offline' });
    await show(s, <OfflineScreen />);
    expect(screen.getByRole('alert')).toHaveTextContent(/No internet connection/);
    await fireEvent.press(screen.getByRole('button', { name: 'Try again' }));
    expect(s.retry).toHaveBeenCalled();
  });
});

describe('messages (DEV-026A)', () => {
  it('home shows how many messages are new and opens them', async () => {
    (api.getPatientMessages as jest.Mock).mockResolvedValue(inbox([msg('11', false), msg('12', false), msg('9', true)]));
    await show(session({ kind: 'ready', me: me(), profile: self }), <HomeScreen me={me()} profile={self} />);
    await fireEvent.press(await screen.findByRole('button', { name: 'Messages (2 new)' }));
    expect(await screen.findByRole('header')).toHaveTextContent('Messages');
    expect(screen.getAllByRole('button', { name: /^New, Shree Sai Hospital/ })).toHaveLength(2);
    await fireEvent.press(screen.getByRole('button', { name: 'Back' }));
    expect(await screen.findByRole('header')).toHaveTextContent('Hello, Sunita Patil');
  });
  it('tapping a new message marks it read; mark all marks the rest', async () => {
    (api.getPatientMessages as jest.Mock).mockResolvedValue(inbox([msg('11', false), msg('12', false)]));
    await show(session({ kind: 'ready', me: me(), profile: self }), <MessagesScreen onBack={jest.fn()} />);
    await fireEvent.press(await screen.findByRole('button', { name: /^New, Shree Sai Hospital, .*Your token is 11\.$/ }));
    expect(api.markPatientMessageRead).toHaveBeenCalledWith('11');
    expect(screen.getAllByRole('button', { name: /^New,/ })).toHaveLength(1);
    await fireEvent.press(screen.getByRole('button', { name: 'Mark all as read' }));
    expect(api.markAllPatientMessagesRead).toHaveBeenCalled();
    expect(screen.queryAllByRole('button', { name: /^New,/ })).toHaveLength(0);
    expect(screen.queryByRole('button', { name: 'Mark all as read' })).toBeNull();
  });
  it('DEV-032: a message with a prescription link opens it in the browser', async () => {
    const { Linking } = jest.requireActual('react-native') as typeof import('react-native');
    const open = jest.spyOn(Linking, 'openURL').mockResolvedValue(undefined);
    const rx = { ...msg('21', false), templateCode: 'rx.ready',
      body: 'Shree Sai Hospital: your prescription from Dr. Kale is ready. Open it here (works for 30 days): https://app.example.in/api/rx/abc_DEF-123' };
    (api.getPatientMessages as jest.Mock).mockResolvedValue(inbox([rx, msg('9', true)]));
    await show(session({ kind: 'ready', me: me(), profile: self }), <MessagesScreen onBack={jest.fn()} />);
    expect(await screen.findAllByRole('button', { name: 'Open the document' })).toHaveLength(1);
    await fireEvent.press(screen.getByRole('button', { name: 'Open the document' }));
    expect(open).toHaveBeenCalledWith('https://app.example.in/api/rx/abc_DEF-123');
    expect(api.markPatientMessageRead).toHaveBeenCalledWith('21');
    expect(firstLink('see https://x.test/a). ok')).toBe('https://x.test/a');
    expect(firstLink('no link here')).toBeNull();
  });
  it('no messages, in Marathi', async () => {
    (api.getPatientMessages as jest.Mock).mockResolvedValue(inbox([]));
    await show(session({ kind: 'ready', me: me(), profile: self }, { lang: 'mr' }), <MessagesScreen onBack={jest.fn()} />);
    expect(await screen.findByText('अजून कोणतेही संदेश नाहीत.')).toBeOnTheScreen();
  });
  it('offline: says so and retries', async () => {
    (api.getPatientMessages as jest.Mock).mockRejectedValueOnce(new Error('offline')).mockResolvedValue(inbox([msg('3', true)]));
    await show(session({ kind: 'ready', me: me(), profile: self }), <MessagesScreen onBack={jest.fn()} />);
    expect(await screen.findByRole('alert')).toHaveTextContent(/could not be loaded/);
    await fireEvent.press(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByRole('button', { name: /^Shree Sai Hospital, .*Your token is 3\.$/ })).toBeOnTheScreen();
  });
});

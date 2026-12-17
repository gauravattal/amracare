import * as Notifications from 'expo-notifications';
import * as SecureStore from 'expo-secure-store';
import * as api from './api/generated/patient';
import { onNotificationTap, registerForPush, unregisterForPush } from './push';
import { KEYS } from './storage';

jest.mock('./api/generated/patient', () => ({
  registerPatientDevice: jest.fn(async () => ({ status: 204 })),
  unregisterPatientDevice: jest.fn(async () => ({ status: 204 })),
}));
const N = Notifications as jest.Mocked<typeof Notifications>;

beforeEach(() => jest.clearAllMocks());

describe('phone notifications (DEV-026A)', () => {
  it('registers this phone with the server and remembers the token for sign-out', async () => {
    expect(await registerForPush()).toBe('registered');
    expect(api.registerPatientDevice).toHaveBeenCalledWith({ pushToken: 'ExponentPushToken[test-phone]', platform: expect.stringMatching(/^(android|ios)$/) });
    expect(await SecureStore.getItemAsync(KEYS.pushToken)).toBe('ExponentPushToken[test-phone]');
    await unregisterForPush();
    expect(api.unregisterPatientDevice).toHaveBeenCalledWith({ pushToken: 'ExponentPushToken[test-phone]' });
    expect(await SecureStore.getItemAsync(KEYS.pushToken)).toBeNull();
  });
  it('a patient who says no is not asked again and nothing is sent', async () => {
    N.getPermissionsAsync.mockResolvedValueOnce({ status: 'denied', canAskAgain: false } as never);
    expect(await registerForPush()).toBe('notAllowed');
    expect(N.requestPermissionsAsync).not.toHaveBeenCalled();
    expect(api.registerPatientDevice).not.toHaveBeenCalled();
  });
  it('asks once when the phone allows asking', async () => {
    N.getPermissionsAsync.mockResolvedValueOnce({ status: 'undetermined', canAskAgain: true } as never);
    expect(await registerForPush()).toBe('registered');
    expect(N.requestPermissionsAsync).toHaveBeenCalledTimes(1);
  });
  it('no token (no Firebase set-up, offline) is harmless', async () => {
    N.getExpoPushTokenAsync.mockRejectedValueOnce(new Error('no FCM'));
    expect(await registerForPush()).toBe('unavailable');
    await expect(unregisterForPush()).resolves.toBeUndefined();   // nothing remembered, nothing to do
    expect(api.unregisterPatientDevice).not.toHaveBeenCalled();
  });
  it('a tapped hospital message opens Messages; other notifications do not', async () => {
    let listener: (r: unknown) => void = () => undefined;
    N.addNotificationResponseReceivedListener.mockImplementationOnce((l) => { listener = l as never; return { remove: jest.fn() }; });
    const open = jest.fn();
    const stop = onNotificationTap(open);
    listener({ notification: { request: { content: { data: { type: 'other' } } } } });
    expect(open).not.toHaveBeenCalled();
    listener({ notification: { request: { content: { data: { type: 'message', id: 'm1' } } } } });
    expect(open).toHaveBeenCalledTimes(1);
    stop();
  });
});

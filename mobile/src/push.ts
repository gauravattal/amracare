// DEV-026A: phone notifications. After sign-in the app asks permission once, gets this phone's Expo push token and
// sends it to the server (POST /api/patient/devices), which then sends hospital messages here for free instead of by
// WhatsApp or SMS. Everything here may fail (no permission, emulator, no Firebase set-up, offline): the app works
// the same, and the Messages screen still shows every message.
import Constants from 'expo-constants';
import * as Device from 'expo-device';
import * as Notifications from 'expo-notifications';
import { Platform } from 'react-native';
import { registerPatientDevice, unregisterPatientDevice } from './api/generated/patient';
import { KEYS, storage } from './storage';

/** Show a message that arrives while the app is open, as a banner. */
export function showWhileOpen(): void {
  Notifications.setNotificationHandler({
    handleNotification: async () => ({ shouldShowBanner: true, shouldShowList: true, shouldPlaySound: true, shouldSetBadge: true }),
  });
}

export type PushResult = 'registered' | 'notAllowed' | 'unavailable';

export async function registerForPush(): Promise<PushResult> {
  try {
    if (!Device.isDevice) return 'unavailable';
    if (Platform.OS === 'android') {
      await Notifications.setNotificationChannelAsync('default', {
        name: 'Hospital messages',
        importance: Notifications.AndroidImportance.HIGH,
      });
    }
    const now = await Notifications.getPermissionsAsync();
    let status = now.status;
    if (status !== 'granted' && now.canAskAgain) status = (await Notifications.requestPermissionsAsync()).status;
    if (status !== 'granted') return 'notAllowed';
    const projectId = Constants.expoConfig?.extra?.eas?.projectId ?? Constants.easConfig?.projectId;
    const token = (await Notifications.getExpoPushTokenAsync(projectId ? { projectId } : undefined)).data;
    await registerPatientDevice({ pushToken: token, platform: Platform.OS === 'ios' ? 'ios' : 'android' });
    await storage.set(KEYS.pushToken, token);
    return 'registered';
  } catch {
    return 'unavailable';
  }
}

/** On sign-out: stop this phone's notifications. Must run while the access token still works. */
export async function unregisterForPush(): Promise<void> {
  try {
    const token = await storage.get(KEYS.pushToken);
    if (!token) return;
    await storage.remove(KEYS.pushToken);
    await unregisterPatientDevice({ pushToken: token });
  } catch {
    // offline: the server turns the device off when Expo reports the app gone, and messages stay in the inbox
  }
}

/** Calls back when the patient taps one of our notifications (including the one that opened the app). */
export function onNotificationTap(fn: () => void): () => void {
  try {
    const sub = Notifications.addNotificationResponseReceivedListener((r) => {
      if (r.notification.request.content.data?.type === 'message') fn();
    });
    void Notifications.getLastNotificationResponseAsync().then((r) => {
      if (r?.notification.request.content.data?.type === 'message') fn();
    }).catch(() => undefined);
    return () => sub.remove();
  } catch {
    return () => undefined;
  }
}

export async function setAppBadge(n: number): Promise<void> {
  try { await Notifications.setBadgeCountAsync(n); } catch { /* not supported on every launcher */ }
}

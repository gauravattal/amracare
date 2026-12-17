// DEV-015: everything the app keeps on the phone goes through here, into the iOS Keychain / Android Keystore
// (expo-secure-store). Only small values: the refresh token, the language, the chosen profile and the push token. No health data.
import * as SecureStore from 'expo-secure-store';

export const KEYS = {
  refreshToken: 'amracare.refresh',
  lang: 'amracare.lang',
  pushToken: 'amracare.push',                       // DEV-026A: this phone's Expo push token, to sign it out
  profile: (userId: string) => `amracare.profile.${userId.replace(/[^A-Za-z0-9._-]/g, '_')}`,
} as const;

const options: SecureStore.SecureStoreOptions = {
  // Readable after the first unlock since restart, never copied to another device or into backups.
  keychainAccessible: SecureStore.AFTER_FIRST_UNLOCK_THIS_DEVICE_ONLY,
};

export const storage = {
  get: (key: string) => SecureStore.getItemAsync(key, options),
  set: (key: string, value: string) => SecureStore.setItemAsync(key, value, options),
  remove: (key: string) => SecureStore.deleteItemAsync(key, options),
};

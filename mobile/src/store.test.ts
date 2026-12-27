// DEV-090 done-when: the store-ready build passes the review checklist (handbook 10a.3). What can be checked in
// the code is checked here; the rest (store forms, screenshots, demo login) is the list in the handbook.
import { readFileSync } from 'fs';
import { join } from 'path';

const app = JSON.parse(readFileSync(join(__dirname, '..', 'app.json'), 'utf8')).expo;

/** Width, height and PNG colour type (2 = RGB, 6 = RGBA) from the IHDR chunk. */
function png(path: string) {
  const b = readFileSync(join(__dirname, '..', path));
  expect(b.subarray(1, 4).toString('ascii')).toBe('PNG');
  return { width: b.readUInt32BE(16), height: b.readUInt32BE(20), colorType: b[25] };
}

describe('store review checklist', () => {
  it('has a release version and build numbers on both stores', () => {
    expect(app.version).toMatch(/^\d+\.\d+\.\d+$/);
    expect(Number.isInteger(app.android.versionCode) && app.android.versionCode >= 1).toBe(true);
    expect(app.ios.buildNumber).toMatch(/^\d+$/);
    expect(app.android.package).toBe('in.amracare.patient');
    expect(app.ios.bundleIdentifier).toBe('in.amracare.patient');
  });

  it('has a 1024 px icon without transparency (App Store) and an adaptive icon (Play)', () => {
    expect(png(app.icon)).toEqual({ width: 1024, height: 1024, colorType: 2 });
    const a = png(app.android.adaptiveIcon.foregroundImage);
    expect([a.width, a.height]).toEqual([1024, 1024]);
  });

  it('asks for no permission it does not use', () => {
    for (const p of ['CAMERA', 'RECORD_AUDIO', 'ACCESS_FINE_LOCATION', 'READ_CONTACTS', 'READ_EXTERNAL_STORAGE', 'SYSTEM_ALERT_WINDOW'])
      expect(app.android.blockedPermissions).toContain(`android.permission.${p}`);
    expect(app.android.allowBackup).toBe(false);   // health data stays off cloud backups
  });

  it('declares encryption and privacy for Apple', () => {
    expect(app.ios.infoPlist.ITSAppUsesNonExemptEncryption).toBe(false);
    const m = app.ios.privacyManifests;
    expect(m.NSPrivacyTracking).toBe(false);
    expect(m.NSPrivacyAccessedAPITypes.map((x: { NSPrivacyAccessedAPIType: string }) => x.NSPrivacyAccessedAPIType))
      .toEqual(expect.arrayContaining(['NSPrivacyAccessedAPICategoryUserDefaults', 'NSPrivacyAccessedAPICategoryFileTimestamp']));
    expect(m.NSPrivacyCollectedDataTypes.map((x: { NSPrivacyCollectedDataType: string }) => x.NSPrivacyCollectedDataType))
      .toEqual(expect.arrayContaining(['NSPrivacyCollectedDataTypePhoneNumber', 'NSPrivacyCollectedDataTypeHealth']));
  });

  it('links a privacy policy and the web page to ask for login deletion, and offers deletion in the app', () => {
    expect(app.extra.privacyPolicyUrl).toMatch(/^https:\/\//);
    expect(app.extra.accountDeletionUrl).toMatch(/^https:\/\//);
    const privacy = readFileSync(join(__dirname, 'screens', 'PrivacyScreen.tsx'), 'utf8');
    expect(privacy).toContain('askToDeleteMyLogin');
  });

  it('opens UPI apps without asking the patient for card or bank details (payments for medical services, outside in-app purchase)', () => {
    const records = readFileSync(join(__dirname, 'screens', 'RecordScreens.tsx'), 'utf8');
    expect(records).toContain('Linking.openURL(r.data.upiLink)');
    expect(app.ios.infoPlist.LSApplicationQueriesSchemes).toContain('upi');
  });

  it('uses the app languages in phone settings', () => {
    const loc = app.plugins.find((p: unknown) => Array.isArray(p) && p[0] === 'expo-localization')[1];
    expect(loc.supportedLocales.android).toEqual(['en', 'mr', 'hi']);
  });
});

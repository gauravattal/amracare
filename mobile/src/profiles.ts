// DEV-015: the profile picker. One mobile number can hold several people (a parent and children, say). Since DEV-022
// the server returns every hospital record carrying the verified number (EC-01), each with its hospital and patient
// number; with no record yet, only the account holder (self). Since DEV-023 children and patients who cannot decide
// appear only through a guardian link with this number (access GUARDIAN, shown as "You are the guardian").
import type { Profile } from './api/generated/patient';
import { KEYS, storage } from './storage';

/** The profile to open without asking: the saved one if still allowed, or the only one. null = show the picker. */
export async function profileToOpen(userId: string, profiles: readonly Profile[]): Promise<Profile | null> {
  if (profiles.length === 0) return null;
  const saved = await storage.get(KEYS.profile(userId));
  const match = profiles.find((p) => p.id === saved);
  if (match) return match;
  return profiles.length === 1 ? profiles[0] : null;
}

export async function rememberProfile(userId: string, profileId: string): Promise<void> {
  await storage.set(KEYS.profile(userId), profileId);
}

/** The account holder first, then the others by name. */
export function sortProfiles(profiles: readonly Profile[]): Profile[] {
  return [...profiles].sort((a, b) => Number(b.self) - Number(a.self) || (a.name ?? '').localeCompare(b.name ?? ''));
}

/** "+919800000002" → "+91 98000 00002" (how Indians write mobile numbers). */
export function formatPhone(e164: string): string {
  const m = /^\+91(\d{5})(\d{5})$/.exec(e164);
  return m ? `+91 ${m[1]} ${m[2]}` : e164;
}

/** The line under a name in the picker: "Shree Sai Hospital · SSH1/2627/000012", or nothing for the account holder. */
export function profileDetail(p: Profile): string {
  return [p.hospital, p.number].filter(Boolean).join(' · ');
}

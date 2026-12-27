// DEV-015: the app's sign-in state, language and chosen profile, shared by every screen.
import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { ApiProblem, setTokenSource } from './api/client';
import { getPatientMe, type PatientMeResponse, type Profile } from './api/generated/patient';
import * as auth from './auth';
import { deviceLang, isLang, type Key, type Lang } from './i18n';
import { profileToOpen, rememberProfile } from './profiles';
import { registerForPush, unregisterForPush } from './push';
import { KEYS, storage } from './storage';

export type SessionState =
  | { kind: 'starting' }
  | { kind: 'signedOut'; notice?: Key }
  | { kind: 'busy' }
  | { kind: 'offline' }
  | { kind: 'ready'; me: PatientMeResponse; profile: Profile | null };

export interface Session {
  state: SessionState;
  lang: Lang;
  setLang(lang: Lang): void;
  signIn(): Promise<void>;
  /** notice: shown on the sign-in screen afterwards (DEV-090: after asking to delete the login) */
  signOut(notice?: Key): Promise<void>;
  chooseProfile(profileId: string): Promise<void>;
  /** Forget the chosen profile so the picker shows again. */
  pickAgain(): void;
  retry(): Promise<void>;
}

export const SessionContext = createContext<Session | null>(null);

export function useSession(): Session {
  const s = useContext(SessionContext);
  if (!s) throw new Error('useSession outside SessionProvider');
  return s;
}

setTokenSource(auth.accessToken);

export function SessionProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<SessionState>({ kind: 'starting' });
  const [lang, setLangState] = useState<Lang>('en');

  const loadMe = useCallback(async () => {
    setState({ kind: 'busy' });
    try {
      const r = await getPatientMe();
      if (r.status !== 200) throw new ApiProblem(r.status, {});
      setState({ kind: 'ready', me: r.data, profile: await profileToOpen(r.data.userId, r.data.profiles) });
      void registerForPush();                         // DEV-026A: messages come here, free, instead of WhatsApp/SMS
    } catch (e) {
      if ((e instanceof ApiProblem && e.status === 401) || auth.isRefused(e)) {
        await auth.signOut();
        setState({ kind: 'signedOut', notice: 'sessionEnded' });
      } else {
        setState({ kind: 'offline' });
      }
    }
  }, []);

  const start = useCallback(async () => {
    const r = await auth.restore();
    if (r === 'signedIn') await loadMe();
    else setState(r === 'offline' ? { kind: 'offline' } : { kind: 'signedOut' });
  }, [loadMe]);

  useEffect(() => {
    (async () => {
      const saved = await storage.get(KEYS.lang).catch(() => null);
      setLangState(isLang(saved) ? saved : deviceLang());
      await start();
    })();
  }, [start]);

  const value = useMemo<Session>(() => ({
    state,
    lang,
    setLang(l) { setLangState(l); void storage.set(KEYS.lang, l).catch(() => undefined); },
    async signIn() {
      setState({ kind: 'busy' });
      const r = await auth.signIn(lang);
      if (r === 'ok') await loadMe();
      else setState({ kind: 'signedOut', notice: r === 'cancelled' ? 'signInCancelled' : 'signInFailed' });
    },
    async signOut(notice?: Key) {
      await unregisterForPush();
      await auth.signOut();
      setState(notice ? { kind: 'signedOut', notice } : { kind: 'signedOut' });
    },
    async chooseProfile(profileId) {
      if (state.kind !== 'ready') return;
      const profile = state.me.profiles.find((p) => p.id === profileId);
      if (!profile) return;
      await rememberProfile(state.me.userId, profile.id);
      setState({ ...state, profile });
    },
    pickAgain() {
      if (state.kind === 'ready') setState({ ...state, profile: null });
    },
    async retry() {
      if (state.kind === 'offline') { setState({ kind: 'starting' }); await start(); }
    },
  }), [state, lang, loadMe, start]);

  return <SessionContext.Provider value={value}>{children}</SessionContext.Provider>;
}

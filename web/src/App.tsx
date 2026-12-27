// DEV-014: staff web app shell. Sign-in page → Keycloak → /callback → shell with the menu from GET /api/me.
// Reception (DEV-022, src/reception), Doctor schedules (DEV-025, src/schedules) and Appointments (DEV-026,
// src/appointments) are real; the other screens are placeholders until their tasks are built.
import { useCallback, useEffect, useRef, useState, type FormEvent, type MouseEvent } from 'react';
import type { User } from 'oidc-client-ts';
import { ApiProblem, onDeviceRefused, setAccessToken, setDeviceCredential, setFacilityId } from './api/client';
import { getMe, getThisDevice, reportDeviceWiped, type Branch, type MeResponse, type ThisDevice } from './api/generated/amracare';
import { CHECK_MS, forgetCredential, loadCredential, wipeLocalData } from './devices/device';
import { DevicesAdmin, ThisDevicePanel } from './devices/DevicePanels';
import { OfflineCounter } from './offline/OfflineCounter';
import { SyncConflicts } from './offline/SyncConflicts';
import { auth, currentUser, displayName, finishSignIn, returnPath, signIn, signOut } from './auth';
import { pickBranch, saveBranch } from './branch';
import { LANG_NAMES, LANGS, saveLang, savedLang, t, type Key, type Lang } from './i18n';
import { menuFor, screenFor, type MenuItem } from './menu';
import { Medicines } from './formulary/Medicines';
import { LabDesk } from './lab/LabDesk';
import { Billing } from './billing/Billing';
import { Pharmacy } from './pharmacy/Pharmacy';
import { Settings } from './settings/Settings';
import { SupportAccess } from './settings/SupportAccess';
import { DataExport } from './settings/DataExport';
import { SetupScreen } from './setup/SetupScreen';
import { StaffScreen } from './staff/StaffScreen';
import { LicenceNotice } from './staff/Licences';
import { SupportConsole } from './ops/SupportConsole';
import { Queue } from './queue/Queue';
import { Triage } from './clinical/Triage';
import { DoctorDesk } from './clinical/DoctorDesk';
import { Appointments } from './appointments/Appointments';
import { Reception } from './reception/Reception';
import { InPatients } from './ipd/InPatients';
import { WardScreen } from './ipd/Ward';
import { Schedules } from './schedules/Schedules';
import { OwnerDashboard } from './reports/OwnerDashboard';
import { PrivacyAdmin } from './privacy/PrivacyAdmin';
import { Claims } from './claims/Claims';
import { Payouts } from './payout/Payouts';
import { Roster } from './roster/Roster';
import { Attendance } from './attendance/Attendance';
import { Payroll } from './payroll/Payroll';
import { TallyScreen } from './tally/Tally';
import { TeleconsultScreen } from './telecon/Teleconsult';

const ME_KEY = 'amracare.me';

type Phase =
  | { kind: 'starting' }
  | { kind: 'signedOut'; notice?: Key }
  | { kind: 'loading'; user: User }
  | { kind: 'failed'; user: User }
  | { kind: 'ready'; user: User; me: MeResponse };

function usePath(): [string, (p: string) => void] {
  const [path, setPath] = useState(() => window.location.pathname);
  useEffect(() => {
    const onPop = () => setPath(window.location.pathname);
    window.addEventListener('popstate', onPop);
    return () => window.removeEventListener('popstate', onPop);
  }, []);
  const go = useCallback((p: string) => {
    if (p !== window.location.pathname) window.history.pushState(null, '', p);
    setPath(p);
  }, []);
  return [path, go];
}

function useOnline(): boolean {
  const [online, setOnline] = useState(() => navigator.onLine);
  useEffect(() => {
    const on = () => setOnline(true), off = () => setOnline(false);
    window.addEventListener('online', on);
    window.addEventListener('offline', off);
    return () => { window.removeEventListener('online', on); window.removeEventListener('offline', off); };
  }, []);
  return online;
}

export default function App() {
  const [lang, setLangState] = useState<Lang>(savedLang);
  const [phase, setPhase] = useState<Phase>({ kind: 'starting' });
  const [path, go] = usePath();
  const online = useOnline();

  const setLang = (l: Lang) => { saveLang(l); setLangState(l); };

  // DEV-046: a removed device deletes everything AmraCare keeps in this browser, reports it, and signs out.
  const wipe = useCallback(async () => {
    try { await reportDeviceWiped(); } catch { /* offline or already reported: wipe anyway */ }
    await wipeLocalData();
    setDeviceCredential(null);
    try { await auth().removeUser(); } catch { /* storage already gone */ }
    setAccessToken(null);
    setPhase({ kind: 'signedOut', notice: 'dvRemovedNotice' });
  }, []);
  useEffect(() => { document.documentElement.lang = lang; }, [lang]);

  useEffect(() => { setDeviceCredential(loadCredential()); }, []);

  const loadMe = useCallback(async (user: User) => {
    setAccessToken(user.access_token);
    setPhase({ kind: 'loading', user });
    try {
      const r = await getMe();
      if (r.status !== 200) throw new Error(`unexpected ${r.status}`);
      setPhase({ kind: 'ready', user, me: r.data });
      if (loadCredential()) localStorage.setItem(ME_KEY, JSON.stringify(r.data));   // DEV-043: to open the offline counter without the server
    } catch (e) {
      const kept = loadCredential() ? localStorage.getItem(ME_KEY) : null;
      if (kept && !(e instanceof ApiProblem)) { setPhase({ kind: 'ready', user, me: JSON.parse(kept) as MeResponse }); return; }
      if (e instanceof ApiProblem && e.status === 401) {
        await auth().removeUser();
        setAccessToken(null);
        setPhase({ kind: 'signedOut', notice: 'sessionEnded' });
      } else {
        setPhase({ kind: 'failed', user });
      }
    }
  }, []);

  // Start: finish a login coming back from Keycloak, or pick up a session still in this tab.
  useEffect(() => {
    let live = true;
    (async () => {
      if (window.location.pathname === '/callback') {
        try {
          const u = await finishSignIn();
          if (!live) return;
          const to = returnPath(u);
          window.history.replaceState(null, '', to);
          go(to);
          await loadMe(u);
        } catch {
          window.history.replaceState(null, '', '/');
          go('/');
          if (live) setPhase({ kind: 'signedOut', notice: 'signInFailed' });
        }
        return;
      }
      const u = await currentUser();
      if (!live) return;
      if (u) await loadMe(u); else setPhase({ kind: 'signedOut' });
    })();
    return () => { live = false; };
  }, [go, loadMe]);

  // Keep the API client's token fresh; end the session if the background renew fails.
  useEffect(() => {
    const m = auth();
    const loaded = (u: User) => setAccessToken(u.access_token);
    const ended = () => {
      if (!navigator.onLine && loadCredential()) return;   // DEV-043: a registered counter keeps working offline; signing in waits for the connection
      setAccessToken(null);
      void m.removeUser();
      setPhase({ kind: 'signedOut', notice: 'sessionEnded' });
    };
    m.events.addUserLoaded(loaded);
    m.events.addAccessTokenExpired(ended);
    m.events.addSilentRenewError(ended);
    return () => {
      m.events.removeUserLoaded(loaded);
      m.events.removeAccessTokenExpired(ended);
      m.events.removeSilentRenewError(ended);
    };
  }, []);

  const offline = online ? null : <p className="banner" role="status">{t('offline', lang)}</p>;

  switch (phase.kind) {
    case 'starting':
    case 'loading':
      return <Centered lang={lang} setLang={setLang}>{offline}<p role="status" className="muted">{t(path === '/callback' || phase.kind === 'loading' ? 'signingIn' : 'loading', lang)}</p></Centered>;
    case 'signedOut':
      return <SignIn lang={lang} setLang={setLang} notice={phase.notice} offline={offline} returnTo={path} />;
    case 'failed':
      return (
        <Centered lang={lang} setLang={setLang}>
          {offline}
          <p role="alert" className="notice">{t('loadFailed', lang)}</p>
          <button className="btn primary" onClick={() => void loadMe(phase.user)}>{t('tryAgain', lang)}</button>
        </Centered>
      );
    case 'ready':
      return <Shell lang={lang} setLang={setLang} user={phase.user} me={phase.me} path={path} go={go} offline={offline} wipe={wipe} />;
  }
}

const OFFLINE_ITEM: MenuItem = { id: 'offline', path: '/offline', label: 'offlineCounter', anyOf: ['PATIENT_REGISTER', 'BILL_CREATE'] };

function LangSelect({ lang, setLang, id }: { lang: Lang; setLang: (l: Lang) => void; id: string }) {
  return (
    <div className="field inline">
      <label htmlFor={id}>{t('language', lang)}</label>
      <select id={id} value={lang} onChange={(e) => setLang(e.target.value as Lang)}>
        {LANGS.map((l) => <option key={l} value={l} lang={l}>{LANG_NAMES[l]}</option>)}
      </select>
    </div>
  );
}

function Logo() {
  return (
    <svg className="logo" viewBox="0 0 32 32" aria-hidden="true" focusable="false">
      <rect width="32" height="32" rx="7" fill="#1f2b4d" />
      <path d="M8 20a8 8 0 0 1 16 0" fill="none" stroke="#f7941d" strokeWidth="3.6" strokeLinecap="round" />
      <circle cx="16" cy="22" r="2.2" fill="#fff" />
    </svg>
  );
}

function Centered({ lang, setLang, children }: { lang: Lang; setLang: (l: Lang) => void; children: React.ReactNode }) {
  return (
    <main id="main" className="centered">
      <div className="card">
        <h1 className="brand"><Logo /><span>{t('appName', lang)}</span></h1>
        {children}
        <LangSelect lang={lang} setLang={setLang} id="lang-c" />
      </div>
    </main>
  );
}

function SignIn({ lang, setLang, notice, offline, returnTo }: {
  lang: Lang; setLang: (l: Lang) => void; notice?: Key; offline: React.ReactNode; returnTo: string;
}) {
  const [busy, setBusy] = useState(false);
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setBusy(true);
    try { await signIn(lang, returnTo === '/callback' ? '/' : returnTo); } catch { setBusy(false); }
  };
  return (
    <main id="main" className="centered">
      <form className="card" onSubmit={submit}>
        <div className="brand"><Logo /><span>{t('appName', lang)}</span></div>
        <h1>{t('signInTitle', lang)}</h1>
        {offline}
        {notice && <p role="alert" className="notice">{t(notice, lang)}</p>}
        <p className="muted">{t('signInLead', lang)}</p>
        <button className="btn primary wide" type="submit" disabled={busy}>{t(busy ? 'signingIn' : 'signIn', lang)}</button>
        <LangSelect lang={lang} setLang={setLang} id="lang-s" />
        <p className="muted small"><a href="/signup">{t('suNewClinic', lang)}</a></p>   {/* DEV-020 */}
      </form>
    </main>
  );
}

function Shell({ lang, setLang, user, me, path, go, offline, wipe }: {
  lang: Lang; setLang: (l: Lang) => void; user: User; me: MeResponse; path: string; go: (p: string) => void; offline: React.ReactNode; wipe: () => Promise<void>;
}) {
  // DEV-046: this device's state; checked at the start, every 30 seconds while registered, and whenever the server refuses it
  const [device, setDevice] = useState<ThisDevice | null>(null);
  const checkDevice = useCallback(async () => {
    try {
      const d = (await getThisDevice()).data as ThisDevice;
      if (d.wipe) { await wipe(); return; }
      if (d.state === 'UNKNOWN') { forgetCredential(); setDeviceCredential(null); }
      setDevice(d);
    } catch { /* offline: try again later */ }
  }, [wipe]);
  useEffect(() => {
    void checkDevice();
    onDeviceRefused((code) => { if (code === 'device-revoked') void wipe(); else void checkDevice(); });
    const h = setInterval(() => { if (loadCredential()) void checkDevice(); }, CHECK_MS);
    return () => { clearInterval(h); onDeviceRefused(null); };
  }, [checkDevice, wipe]);
  const mustRegister = device?.state !== 'ACTIVE' && !!device?.required;
  // DEV-043: the offline counter, on registered devices only, for those who register patients or make bills
  const offlineOk = !!loadCredential() && ['PATIENT_REGISTER', 'BILL_CREATE'].some((p) => me.permissions.includes(p));
  const items = offlineOk ? [...menuFor(me.permissions), OFFLINE_ITEM] : menuFor(me.permissions);
  const [branch, setBranch] = useState<Branch | null>(() => pickBranch(me.userId, me.facilities));
  // Set while rendering, not in an effect: a screen's own effects run before this component's, and their first API
  // call must already carry the newly chosen branch (DEV-027 found the old one being sent after a switch).
  setFacilityId(branch?.id ?? null);
  const screen = path === OFFLINE_ITEM.path ? (offlineOk ? OFFLINE_ITEM : 'denied') : screenFor(path, me.permissions);
  const heading = useRef<HTMLHeadingElement>(null);
  const first = useRef(true);

  // After moving to another screen, put keyboard and screen-reader focus on its heading.
  useEffect(() => {
    if (first.current) { first.current = false; return; }
    heading.current?.focus();
  }, [path]);

  const title = screen === 'home' ? t('home', lang) : screen === 'denied' ? t('notAllowed', lang) : t(screen.label, lang);
  useEffect(() => { document.title = `${title} · AmraCare`; }, [title]);

  const link = (to: string) => (e: MouseEvent<HTMLAnchorElement>) => {
    if (e.metaKey || e.ctrlKey || e.shiftKey || e.button !== 0) return;
    e.preventDefault();
    go(to);
  };

  const chooseBranch = (id: string) => {
    const b = me.facilities.find((f) => f.id === id) ?? null;
    if (b) { saveBranch(me.userId, b.id); setBranch(b); }
  };

  return (
    <div className="shell">
      <a className="skip" href="#main">{t('skip', lang)}</a>
      <header className="top">
        <a className="brand" href="/" onClick={link('/')}><Logo /><span>{t('appName', lang)}</span></a>
        <div className="top-tools">
          {me.facilities.length > 0 && (
            <div className="field inline">
              <label htmlFor="branch">{t('branch', lang)}</label>
              <select id="branch" value={branch?.id ?? ''} onChange={(e) => chooseBranch(e.target.value)}>
                {me.facilities.map((f) => <option key={f.id} value={f.id}>{f.name}</option>)}
              </select>
            </div>
          )}
          <LangSelect lang={lang} setLang={setLang} id="lang" />
          <span className="who"><span className="sr-only">{t('signedInAs', lang)} </span>{displayName(user)}</span>
          <button className="btn ghost" onClick={() => void signOut()}>{t('signOut', lang)}</button>
        </div>
      </header>
      <nav className="side" aria-label={t('menu', lang)}>
        <ul>
          <li><a href="/" onClick={link('/')} aria-current={screen === 'home' ? 'page' : undefined}>{t('home', lang)}</a></li>
          {items.map((m) => (
            <li key={m.id}>
              <a href={m.path} onClick={link(m.path)} aria-current={screen !== 'home' && screen !== 'denied' && screen.id === m.id ? 'page' : undefined}>
                {t(m.label, lang)}
              </a>
            </li>
          ))}
        </ul>
      </nav>
      <main id="main" className="content" tabIndex={-1}>
        {offline}
        <h1 ref={heading} tabIndex={-1}>{title}</h1>
        {branch && <p className="muted branch-now">{t('branch', lang)}: {branch.name}</p>}
        {/* AmraCare's own support staff (OPS_MANAGE only) work across hospitals and have no branch (DEV-048). */}
        {me.facilities.length > 0 && <LicenceNotice lang={lang} />}
        {me.facilities.length === 0 && !(me.permissions.length > 0 && me.permissions.every((p) => p === 'OPS_MANAGE')) && <p role="alert" className="notice">{t('noBranch', lang)}</p>}
        {screen !== 'home' && screen !== 'denied' && screen.id === 'offline' ? <OfflineCounter lang={lang} userName={displayName(user)} hospital={branch?.name ?? ''} />
          : mustRegister
          ? <ThisDevicePanel lang={lang} state={device} onRegistered={() => void checkDevice()} />
          : <ScreenBody screen={screen} lang={lang} items={items} link={link} go={go} roles={me.roles} permissions={me.permissions} branchId={branch?.id ?? null}
              branches={me.facilities} device={device} onRegistered={() => void checkDevice()} />}
      </main>
    </div>
  );
}

function ScreenBody({ screen, lang, items, link, go, roles, permissions, branchId, branches, device, onRegistered }: {
  screen: MenuItem | 'home' | 'denied'; lang: Lang; items: MenuItem[]; link: (to: string) => (e: MouseEvent<HTMLAnchorElement>) => void; go: (path: string) => void; roles: readonly string[];
  permissions: readonly string[]; branchId: string | null; branches: readonly Branch[]; device: ThisDevice | null; onRegistered: () => void;
}) {
  if (screen === 'denied') return null;
  if (screen === 'home') {
    return (
      <>
        <p className="muted">{t('homeLead', lang)}</p>
        <ul className="tiles">
          {items.map((m) => <li key={m.id}><a className="tile" href={m.path} onClick={link(m.path)}>{t(m.label, lang)}</a></li>)}
        </ul>
        <ThisDevicePanel lang={lang} state={device} onRegistered={onRegistered} />
      </>
    );
  }
  // key: a branch switch starts the screen afresh, so nothing from the other branch stays on it.
  if (screen.id === 'reception') return <Reception key={branchId ?? ''} lang={lang} permissions={permissions} />;
  if (screen.id === 'appointments') return <Appointments key={branchId ?? ''} lang={lang} branchId={branchId} />;
  if (screen.id === 'settings') return <>
    <Settings key={branchId ?? ''} lang={lang} branchName={branches.find((b) => b.id === branchId)?.name ?? ''} />
    {permissions.includes('DEVICE_MANAGE') && <DevicesAdmin key={`d${branchId ?? ''}`} lang={lang} />}
    {permissions.includes('PATIENT_MERGE') && <SyncConflicts key={`c${branchId ?? ''}`} lang={lang} />}
    {permissions.includes('SUPPORT_GRANT') && <SupportAccess key={`s${branchId ?? ''}`} lang={lang} />}   {/* DEV-048 */}
    {permissions.includes('DATA_EXPORT') && <DataExport key={`x${branchId ?? ''}`} lang={lang} branches={branches} />}   {/* DEV-049 */}
  </>;
  if (screen.id === 'ops') return <SupportConsole lang={lang} />;   // DEV-048
  if (screen.id === 'setup') return <SetupScreen key={branchId ?? ''} lang={lang} go={go} />;   // DEV-020
  if (screen.id === 'staff') return <StaffScreen key={branchId ?? ''} lang={lang} branches={branches} isOwner={roles.includes('owner')} />;   // DEV-021
  if (screen.id === 'queue') return <Queue key={branchId ?? ''} lang={lang} branchId={branchId} />;
  if (screen.id === 'triage') return <Triage key={branchId ?? ''} lang={lang} branchId={branchId} />;
  if (screen.id === 'opd') return <DoctorDesk key={branchId ?? ''} lang={lang} branchId={branchId} permissions={permissions} />;
  if (screen.id === 'billing') return <Billing key={branchId ?? ''} lang={lang} permissions={permissions} />;
  if (screen.id === 'pharmacy') return <Pharmacy key={branchId ?? ''} lang={lang} permissions={permissions} />;
  if (screen.id === 'lab') return <LabDesk key={branchId ?? ''} lang={lang} permissions={permissions} />;
  if (screen.id === 'medicines') return <Medicines key={branchId ?? ''} lang={lang} />;
  if (screen.id === 'privacy') return <PrivacyAdmin key={branchId ?? ''} lang={lang} />;   // DEV-045
  if (screen.id === 'reports') return <OwnerDashboard key={branchId ?? ''} lang={lang} branchCount={branches.length} />;   // DEV-044
  if (screen.id === 'inpatients') return <InPatients key={branchId ?? ''} lang={lang} permissions={permissions} />;   // DEV-051
  if (screen.id === 'payroll') return <Payroll key={branchId ?? ''} lang={lang} permissions={permissions} />;   // DEV-079
  if (screen.id === 'teleconsult') return <TeleconsultScreen key={branchId ?? ''} lang={lang} />;   // DEV-095
  if (screen.id === 'tally') return <TallyScreen key={branchId ?? ''} lang={lang} />;   // DEV-082
  if (screen.id === 'attendance') return <Attendance key={branchId ?? ''} lang={lang} permissions={permissions} />;   // DEV-078
  if (screen.id === 'roster') return <Roster key={branchId ?? ''} lang={lang} permissions={permissions} />;   // DEV-077
  if (screen.id === 'payouts') return <Payouts key={branchId ?? ''} lang={lang} permissions={permissions} />;   // DEV-075
  if (screen.id === 'claims') return <Claims key={branchId ?? ''} lang={lang} permissions={permissions} />;   // DEV-073
  if (screen.id === 'ward') return <WardScreen key={branchId ?? ''} lang={lang} permissions={permissions} />;   // DEV-050
  if (screen.id === 'schedules') return <Schedules key={branchId ?? ''} lang={lang} permissions={permissions} branches={branches} branchId={branchId} />;
  return <p className="placeholder">{t('comingSoon', lang)}</p>;
}

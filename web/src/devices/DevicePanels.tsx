// DEV-046 (handbook 9z): "This device" for every staff member (register it with the admin's code), and the admin's
// Devices panel (codes, the list, Remove and wipe, Require registered devices).
import { useCallback, useEffect, useId, useState } from 'react';
import { ApiProblem, setDeviceCredential } from '../api/client';
import {
  createDeviceCode, getDeviceSettings, listDevices, registerDevice, revokeDevice, saveDeviceSettings,
  type Device, type DeviceKind, type NewCode, type Registered, type ThisDevice,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';
import { normalCode, saveCredential } from './device';

const KINDS: { value: DeviceKind; label: Key }[] = [
  { value: 'COUNTER', label: 'dvKindCounter' }, { value: 'TABLET', label: 'dvKindTablet' }, { value: 'PHONE', label: 'dvKindPhone' }, { value: 'OTHER', label: 'dvKindOther' },
];
const ERRORS: Record<string, Key> = {
  'device-code-wrong': 'dvErrCodeWrong', 'device-code-used': 'dvErrCodeUsed', 'device-code-expired': 'dvErrCodeExpired',
  'device-code-other-branch': 'dvErrOtherBranch', 'device-not-active': 'dvErrNotActive',
};
function problem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    if (e.status === 403) return t('errDenied', lang);
    if (ERRORS[e.code]) return t(ERRORS[e.code], lang);
  }
  return t('errGeneric', lang);
}
const when = (iso: string | null | undefined, lang: Lang) => (iso ? new Date(iso).toLocaleString(lang === 'en' ? 'en-IN' : `${lang}-IN`) : '—');

/** This browser: registered (name) or a form to register it with a code. */
export function ThisDevicePanel({ lang, state, onRegistered }: { lang: Lang; state: ThisDevice | null; onRegistered: (r: Registered) => void }) {
  const [code, setCode] = useState('');
  const [error, setError] = useState<string | null>(null);
  const id = useId();
  if (!state) return null;
  if (state.state === 'ACTIVE') return <p className="muted" role="status">{fill(t('dvThisRegistered', lang), { name: state.name ?? '' })}</p>;
  const register = async () => {
    setError(null);
    const c = normalCode(code);
    if (!c) { setError(t('dvErrCodeShape', lang)); return; }
    try {
      const r = (await registerDevice({ code: c, userAgent: navigator.userAgent.slice(0, 300) })).data as Registered;
      saveCredential(r.credential);
      setDeviceCredential(r.credential);
      onRegistered(r);
    } catch (e) { setError(problem(e, lang)); }
  };
  return (
    <section className={state.required ? 'panel stack notice-panel' : 'panel stack'} aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('dvThisTitle', lang)}</h2>
      <p className={state.required ? '' : 'muted'}>{t(state.required ? 'dvRequiredLead' : 'dvOptionalLead', lang)}</p>
      <div className="field inline"><label htmlFor={`${id}-c`}>{t('dvCode', lang)}</label>
        <input id={`${id}-c`} autoComplete="off" autoCapitalize="characters" maxLength={12} value={code} onChange={(e) => setCode(e.target.value)} /></div>
      {error && <p role="alert" className="notice">{error}</p>}
      <div className="actions"><button type="button" className="btn primary" onClick={() => void register()}>{t('dvRegister', lang)}</button></div>
    </section>
  );
}

/** The admin's devices: Require registered devices, a code for a new one, the list with Remove and wipe. */
export function DevicesAdmin({ lang }: { lang: Lang }) {
  const [devices, setDevices] = useState<Device[] | null>(null);
  const [required, setRequired] = useState(false);
  const [name, setName] = useState('');
  const [kind, setKind] = useState<DeviceKind>('COUNTER');
  const [code, setCode] = useState<NewCode | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState<string | null>(null);
  const id = useId();
  const load = useCallback(async () => {
    setDevices((await listDevices()).data as Device[]);
    setRequired(((await getDeviceSettings()).data as { required: boolean }).required);
  }, []);
  useEffect(() => { void load().catch((e) => setError(problem(e, lang))); }, [load, lang]);
  const act = async (f: () => Promise<unknown>, msg: string) => {
    setError(null); setDone(null);
    try { await f(); setDone(msg); await load(); } catch (e) { setError(problem(e, lang)); }
  };
  if (!devices) return error ? <p role="alert" className="notice">{error}</p> : null;
  return (
    <section className="stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('dvTitle', lang)}</h2>
      <p className="muted">{t('dvLead', lang)}</p>
      <label className="check"><input type="checkbox" checked={required} onChange={(e) => { const v = e.target.checked; setRequired(v); void act(() => saveDeviceSettings({ required: v }), t('saved', lang)); }} />
        {' '}{t('dvRequire', lang)}</label>
      <fieldset className="stack calc">
        <legend>{t('dvAdd', lang)}</legend>
        <div className="field inline"><label htmlFor={`${id}-n`}>{t('dvName', lang)}</label><input id={`${id}-n`} maxLength={60} value={name} onChange={(e) => setName(e.target.value)} /></div>
        <div className="field inline"><label htmlFor={`${id}-k`}>{t('dvKind', lang)}</label>
          <select id={`${id}-k`} value={kind} onChange={(e) => setKind(e.target.value as DeviceKind)}>{KINDS.map((k) => <option key={k.value} value={k.value}>{t(k.label, lang)}</option>)}</select></div>
        <div className="actions"><button type="button" className="btn" onClick={() => {
          if (!name.trim()) { setError(t('dvErrName', lang)); return; }
          void act(async () => { setCode((await createDeviceCode({ name: name.trim(), kind })).data as NewCode); setName(''); }, '');
        }}>{t('dvGetCode', lang)}</button></div>
        {code && <p role="status" className="notice ok">{fill(t('dvCodeShown', lang), { name: code.name, until: when(code.expiresAt, lang) })} <strong className="device-code">{code.code}</strong></p>}
      </fieldset>
      {done && <p role="status" className="notice ok">{done}</p>}
      {error && <p role="alert" className="notice">{error}</p>}
      {devices.length > 0 && <ul className="results" aria-label={t('dvList', lang)}>
        {devices.map((d) => <DeviceRow key={d.id} lang={lang} d={d} onRevoke={(reason) => act(() => revokeDevice(d.id, { reason }), fill(t('dvRevoked', lang), { name: d.name }))} />)}
      </ul>}
    </section>
  );
}

function DeviceRow({ lang, d, onRevoke }: { lang: Lang; d: Device; onRevoke: (reason: string) => Promise<void> }) {
  const [reason, setReason] = useState('');
  const [problemText, setProblem] = useState<string | null>(null);
  const id = useId();
  const kind = KINDS.find((k) => k.value === d.kind)!;
  return (
    <li className="stack">
      <span><strong>{d.name}</strong> · {t(kind.label, lang)} · {d.state === 'ACTIVE'
        ? fill(t('dvSeen', lang), { when: when(d.lastSeenAt, lang), who: d.lastSeenName ?? '—' })
        : fill(t(d.wipedAt ? 'dvWiped' : 'dvRemovedWaiting', lang), { when: when(d.revokedAt, lang), reason: d.revokeReason ?? '' })}</span>
      {d.state === 'ACTIVE' && <div className="actions">
        <div className="field inline"><label htmlFor={`${id}-r`}>{t('dvWhy', lang)}</label><input id={`${id}-r`} maxLength={200} value={reason} onChange={(e) => setReason(e.target.value)} /></div>
        <button type="button" className="btn ghost" onClick={() => {
          if (!reason.trim()) { setProblem(t('errReasonNeeded', lang)); return; }
          setProblem(null);
          void onRevoke(reason.trim());
        }}>{fill(t('dvRevoke', lang), { name: d.name })}</button>
      </div>}
      {problemText && <p role="alert" className="notice">{problemText}</p>}
    </li>
  );
}

// DEV-021 /staff "Staff & roles" (STAFF_MANAGE; handbook 9ah, 10.1 point 34). Everyone's login with roles, branches
// and status; invite (a link to choose the password goes to their mobile), change, turn off with a reason, turn on,
// send a new link, and each person's history. Owner and admin roles are shown to owners only: the server refuses others.
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import { ApiProblem } from '../api/client';
import {
  disableStaff, enableStaff, inviteStaff, listDoctors, listStaff, sendStaffLink, staffHistory, updateStaff,
  type Doctor, type StaffChange, type StaffMember,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { LANG_NAMES, LANGS, t, type Key, type Lang } from '../i18n';
import { StaffLicences } from './Licences';

type Role = 'reception' | 'doctor' | 'nurse' | 'pharmacist' | 'billing' | 'admin' | 'owner';
const ROLES: readonly Role[] = ['reception', 'doctor', 'nurse', 'pharmacist', 'billing', 'admin', 'owner'];
const HIGH: readonly Role[] = ['admin', 'owner'];
const ROLE_KEY: Record<Role, Key> = {
  reception: 'sfRoleReception', doctor: 'sfRoleDoctor', nurse: 'sfRoleNurse', pharmacist: 'sfRolePharmacist',
  billing: 'sfRoleBilling', admin: 'sfRoleAdmin', owner: 'sfRoleOwner',
};
const ACTION_KEY: Record<string, Key> = {
  'staff.invited': 'sfActInvited', 'staff.updated': 'sfActUpdated', 'staff.disabled': 'sfActDisabled', 'staff.enabled': 'sfActEnabled',
  'staff.link_sent': 'sfActLink', 'staff.password_set': 'sfActPassword',
};
interface BranchRef { id: string; name: string }

function problem(x: unknown, lang: Lang): string {
  const byCode: Record<string, Key> = {
    'bad-phone': 'suErrPhone', 'bad-login-name': 'suErrLogin', 'login-name-taken': 'suErrLoginTaken', 'staff-owner-only': 'sfErrOwnerOnly',
    'staff-self': 'sfErrSelf', 'last-owner': 'sfErrLastOwner', 'staff-branch': 'sfErrBranch', 'staff-doctor-role': 'sfErrDoctorRole',
    'doctor-linked': 'sfErrDoctorLinked', 'staff-disabled': 'sfErrDisabled', 'changed-by-someone-else': 'sfErrChanged',
  };
  if (x instanceof ApiProblem && byCode[x.code]) return t(byCode[x.code], lang);
  if (x instanceof ApiProblem && x.status === 403) return t('errForbidden', lang);
  if (x instanceof ApiProblem && x.status === 400) return t('suErrForm', lang);
  return t('suFailed', lang);
}
const when = (iso: string, lang: Lang) =>
  new Date(iso).toLocaleString(lang === 'en' ? 'en-IN' : `${lang}-IN`, { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Kolkata' });

export function StaffScreen({ lang, branches, isOwner }: { lang: Lang; branches: readonly BranchRef[]; isOwner: boolean }) {
  const [list, setList] = useState<StaffMember[] | null>(null);
  const [doctors, setDoctors] = useState<Doctor[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [inviting, setInviting] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const reload = useCallback(() => {
    listStaff().then((r) => setList(r.data as StaffMember[])).catch((e) => setError(problem(e, lang)));
    listDoctors({ includeInactive: false }).then((r) => setDoctors(r.data as Doctor[])).catch(() => setDoctors([]));
  }, [lang]);
  useEffect(() => { reload(); }, [reload]);
  const code = list?.[0]?.username.split('.')[0] ?? '';
  const branchName = (id: string) => branches.find((b) => b.id === id)?.name ?? t('sfOtherBranch', lang);
  return (
    <section aria-labelledby="staff-h" className="stack-gap">
      <h2 id="staff-h">{t('staff', lang)}</h2>
      <p className="muted">{t('sfLead', lang)}</p>
      {error && <p role="alert" className="notice">{error}</p>}
      {notice && <p role="status" className="success">{notice}</p>}
      {!inviting && <p><button type="button" className="btn primary" onClick={() => { setInviting(true); setNotice(null); }}>{t('sfInvite', lang)}</button></p>}
      {inviting && <StaffForm lang={lang} branches={branches} doctors={doctors} isOwner={isOwner} code={code}
        onCancel={() => setInviting(false)}
        onDone={(m) => { setInviting(false); setNotice(fill(t('sfInvited', lang), { name: m.fullName, end: m.phone.slice(-4) })); reload(); }} />}
      <ul className="results" aria-label={t('staff', lang)}>
        {list?.map((m) => <Row key={m.id} lang={lang} m={m} branches={branches} doctors={doctors} isOwner={isOwner} branchName={branchName} onChange={reload} />)}
      </ul>
      <StaffLicences lang={lang} />
    </section>
  );
}

function Row({ lang, m, branches, doctors, isOwner, branchName, onChange }: {
  lang: Lang; m: StaffMember; branches: readonly BranchRef[]; doctors: Doctor[]; isOwner: boolean; branchName: (id: string) => string; onChange: () => void;
}) {
  const [mode, setMode] = useState<'none' | 'edit' | 'disable' | 'history'>('none');
  const [reason, setReason] = useState('');
  const [history, setHistory] = useState<StaffChange[] | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const [msg, setMsg] = useState<string | null>(null);
  const id = useId();
  const high = (m.roles as Role[]).some((r) => HIGH.includes(r));
  const canTouch = isOwner || !high;
  const status: Key = m.status === 'ACTIVE' ? 'sfActive' : m.status === 'INVITED' ? 'sfInvitedStatus' : 'sfDisabled';
  const act = (p: Promise<unknown>, done?: string) => { setErr(null); setMsg(null); p.then(() => { setMode('none'); if (done) setMsg(done); onChange(); }).catch((x) => setErr(problem(x, lang))); };
  return (
    <li className="stack">
      <div className="row-between">
        <span>
          <strong>{m.fullName}</strong>{m.me && <span className="muted"> ({t('sfYou', lang)})</span>}
          <span className={m.status === 'DISABLED' ? 'pill warn' : 'pill'}>{t(status, lang)}</span>
          <br /><span className="muted small mono">{m.username}</span>
          <span className="muted small"> · {(m.roles as Role[]).map((r) => t(ROLE_KEY[r], lang)).join(', ')} · {m.branchIds.map(branchName).join(', ')}
            {m.doctorName ? ` · ${m.doctorName}` : ''}{m.status === 'INVITED' && m.linkExpiresAt ? ` · ${fill(t('sfLinkUntil', lang), { when: when(m.linkExpiresAt, lang) })}` : ''}
            {m.disabledReason ? ` · ${m.disabledReason}` : ''}</span>
        </span>
        <span className="actions">
          {canTouch && m.status !== 'DISABLED' && <button type="button" className="btn ghost" onClick={() => setMode(mode === 'edit' ? 'none' : 'edit')}>{t('stEdit', lang)}<span className="sr-only"> {m.fullName}</span></button>}
          {canTouch && m.status !== 'DISABLED' && !m.me && <button type="button" className="btn ghost" onClick={() => setMode(mode === 'disable' ? 'none' : 'disable')}>{t('sfTurnOff', lang)}<span className="sr-only"> {m.fullName}</span></button>}
          {canTouch && m.status === 'DISABLED' && <button type="button" className="btn ghost" onClick={() => act(enableStaff(m.id), t('sfTurnedOn', lang))}>{t('sfTurnOn', lang)}<span className="sr-only"> {m.fullName}</span></button>}
          {canTouch && m.status !== 'DISABLED' && <button type="button" className="btn ghost" onClick={() => act(sendStaffLink(m.id, { lang }), fill(t('sfLinkSent', lang), { end: m.phone.slice(-4) }))}>
            {t(m.status === 'INVITED' ? 'sfResend' : 'sfNewPassword', lang)}<span className="sr-only"> {m.fullName}</span></button>}
          <button type="button" className="btn ghost" onClick={() => {
            if (mode === 'history') { setMode('none'); return; }
            staffHistory(m.id).then((r) => { setHistory(r.data as StaffChange[]); setMode('history'); }).catch((x) => setErr(problem(x, lang)));
          }}>{t('sfHistory', lang)}<span className="sr-only"> {m.fullName}</span></button>
        </span>
      </div>
      {msg && <p role="status" className="success">{msg}</p>}
      {err && <p role="alert" className="notice">{err}</p>}
      {mode === 'edit' && <StaffForm lang={lang} branches={branches} doctors={doctors} isOwner={isOwner} code="" existing={m}
        onCancel={() => setMode('none')} onDone={() => { setMode('none'); setMsg(t('saved', lang)); onChange(); }} />}
      {mode === 'disable' && (
        <form noValidate aria-label={fill(t('sfTurnOffForm', lang), { name: m.fullName })} className="mini-form"
          onSubmit={(e: FormEvent) => { e.preventDefault(); if (reason.trim().length < 5) { setErr(t('sfErrReason', lang)); return; } act(disableStaff(m.id, { reason: reason.trim() }), t('sfTurnedOff', lang)); }}>
          <div className="field"><label htmlFor={`${id}-r`}>{t('sfWhyOff', lang)}</label>
            <input id={`${id}-r`} value={reason} onChange={(e) => setReason(e.target.value)} maxLength={300} lang={lang} /></div>
          <p className="muted small">{t('sfOffNote', lang)}</p>
          <div className="actions">
            <button type="submit" className="btn primary">{t('sfTurnOffConfirm', lang)}</button>
            <button type="button" className="btn ghost" onClick={() => setMode('none')}>{t('cancel', lang)}</button>
          </div>
        </form>
      )}
      {mode === 'history' && history && (
        <table className="support-table small" aria-label={fill(t('sfHistoryOf', lang), { name: m.fullName })}>
          <thead><tr><th scope="col">{t('sptWhen', lang)}</th><th scope="col">{t('sfWho', lang)}</th><th scope="col">{t('sfWhat', lang)}</th></tr></thead>
          <tbody>{history.map((h, i) => (
            <tr key={i}><td>{when(h.at, lang)}</td><td>{h.byName}</td>
              <td>{ACTION_KEY[h.action] ? t(ACTION_KEY[h.action], lang) : h.action}{typeof h.details.reason === 'string' ? ` — ${h.details.reason}` : ''}</td></tr>
          ))}</tbody>
        </table>
      )}
    </li>
  );
}

function StaffForm({ lang, branches, doctors, isOwner, code, existing, onCancel, onDone }: {
  lang: Lang; branches: readonly BranchRef[]; doctors: Doctor[]; isOwner: boolean; code: string; existing?: StaffMember;
  onCancel: () => void; onDone: (m: StaffMember) => void;
}) {
  const [f, setF] = useState({
    fullName: existing?.fullName ?? '', phone: existing ? existing.phone.replace(/^\+91/, '') : '', loginName: '',
    roles: (existing?.roles as Role[] | undefined) ?? [] as Role[], branchIds: existing?.branchIds ?? (branches.length === 1 ? [branches[0].id] : []),
    doctorId: existing?.doctorId ?? '', lang,
  });
  const [err, setErr] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const id = useId();
  const roles = ROLES.filter((r) => isOwner || !HIGH.includes(r));
  const toggle = <T,>(list: T[], v: T) => (list.includes(v) ? list.filter((x) => x !== v) : [...list, v]);
  const freeDoctors = doctors.filter((d) => !d.hasLogin || d.id === existing?.doctorId);
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (!f.fullName.trim() || !f.phone.trim() || (!existing && !f.loginName.trim())) { setErr(t('suErrMissing', lang)); return; }
    if (f.roles.length === 0) { setErr(t('sfErrRoles', lang)); return; }
    if (f.branchIds.length === 0) { setErr(t('sfErrBranches', lang)); return; }
    setBusy(true); setErr(null);
    const doctor = f.roles.includes('doctor') && f.doctorId ? { doctorId: f.doctorId } : {};
    try {
      const r = existing
        ? await updateStaff(existing.id, { fullName: f.fullName.trim(), phone: f.phone, roles: f.roles, branchIds: f.branchIds, version: existing.version, ...doctor })
        : await inviteStaff({ fullName: f.fullName.trim(), phone: f.phone, loginName: f.loginName.trim().toLowerCase(), roles: f.roles, branchIds: f.branchIds,
          lang: f.lang, ...doctor });
      onDone(r.data as StaffMember);
    } catch (x) { setErr(problem(x, lang)); }
    finally { setBusy(false); }
  };
  const label = existing ? fill(t('sfEditForm', lang), { name: existing.fullName }) : t('sfInvite', lang);
  return (
    <form noValidate aria-label={label} onSubmit={(e) => void submit(e)} className="mini-form">
      <div className="field"><label htmlFor={`${id}-n`}>{t('sfFullName', lang)}</label>
        <input id={`${id}-n`} value={f.fullName} onChange={(e) => setF({ ...f, fullName: e.target.value })} maxLength={120} lang={lang} /></div>
      <div className="field"><label htmlFor={`${id}-p`}>{t('sfMobile', lang)}</label>
        <input id={`${id}-p`} value={f.phone} onChange={(e) => setF({ ...f, phone: e.target.value })} inputMode="tel" maxLength={14} /></div>
      {existing && <p className="muted small">{t('sfMobileNote', lang)}</p>}
      {!existing && <>
        <div className="field"><label htmlFor={`${id}-l`}>{t('suLoginNameField', lang)}</label>
          <input id={`${id}-l`} value={f.loginName} onChange={(e) => setF({ ...f, loginName: e.target.value })} maxLength={31} autoCapitalize="none" className="mono" /></div>
        {code && f.loginName.trim() && <p className="muted small">{fill(t('sfTheirLogin', lang), { login: `${code}.${f.loginName.trim().toLowerCase()}` })}</p>}
      </>}
      <fieldset className="choices">
        <legend>{t('sfRoles', lang)}</legend>
        {roles.map((r) => (
          <label key={r} className="choice"><input type="checkbox" checked={f.roles.includes(r)} onChange={() => setF({ ...f, roles: toggle(f.roles, r) })} /> {t(ROLE_KEY[r], lang)}</label>
        ))}
      </fieldset>
      <fieldset className="choices">
        <legend>{t('stBranches', lang)}</legend>
        {branches.map((b) => (
          <label key={b.id} className="choice"><input type="checkbox" checked={f.branchIds.includes(b.id)} onChange={() => setF({ ...f, branchIds: toggle(f.branchIds, b.id) })} /> {b.name}</label>
        ))}
      </fieldset>
      {f.roles.includes('doctor') && freeDoctors.length > 0 && (
        <div className="field"><label htmlFor={`${id}-d`}>{t('sfWhichDoctor', lang)}</label>
          <select id={`${id}-d`} value={f.doctorId} onChange={(e) => setF({ ...f, doctorId: e.target.value })}>
            <option value="">{t('sfNoDoctor', lang)}</option>
            {freeDoctors.map((d) => <option key={d.id} value={d.id}>{d.fullName}</option>)}
          </select></div>
      )}
      {!existing && (
        <div className="field"><label htmlFor={`${id}-g`}>{t('sfMessageLang', lang)}</label>
          <select id={`${id}-g`} value={f.lang} onChange={(e) => setF({ ...f, lang: e.target.value as Lang })}>
            {LANGS.map((l) => <option key={l} value={l}>{LANG_NAMES[l]}</option>)}
          </select></div>
      )}
      {!existing && <p className="muted small">{t('sfInviteNote', lang)}</p>}
      {err && <p role="alert" className="notice">{err}</p>}
      <div className="actions">
        <button type="submit" className="btn primary" disabled={busy}>{existing ? t('sfSave', lang) : t('sfSendInvite', lang)}</button>
        <button type="button" className="btn ghost" onClick={onCancel}>{t('cancel', lang)}</button>
      </div>
    </form>
  );
}

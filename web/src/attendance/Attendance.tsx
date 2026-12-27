// DEV-078 attendance from the phone (/attendance, handbook 9bc): check in and out with the phone's location and a
// selfie, in the staff web app on the phone. Supervisors (ROSTER_MANAGE) see the day, confirm flagged days (EC-52) and
// set the branch's place.
import { useCallback, useEffect, useId, useRef, useState, type FormEvent } from 'react';
import {
  confirmAttendance, getAttendanceSetting, getMyAttendance, listAttendance, listFlaggedAttendance, listMyPayslips, punchAttendance, saveAttendanceSetting,
  type AttendanceDay, type Payslip, type AttendanceSetting, type MyAttendance,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { inr } from '../billing/billing';
import { monthName } from '../payroll/payroll';
import { t, type Key, type Lang } from '../i18n';
import { todayIst } from '../schedules/schedules';
import { attendanceProblem, istClock, istInstant, newPunchId, worked } from './attendance';

type Msg = { ok: boolean; text: string } | null;
type Fix = { latitude: number; longitude: number; accuracy: number };

function locate(): Promise<Fix> {
  return new Promise((resolve, reject) => {
    if (!navigator.geolocation) { reject(new Error('atErrNoLocation')); return; }
    navigator.geolocation.getCurrentPosition(
      (p) => resolve({ latitude: p.coords.latitude, longitude: p.coords.longitude, accuracy: Math.round(p.coords.accuracy) }),
      () => reject(new Error('atErrNoLocation')), { enableHighAccuracy: true, timeout: 20_000, maximumAge: 0 });
  });
}

/** The photo as a JPEG no wider than 640 px (small enough to send; any phone photo format the browser can show). */
async function shrink(file: File): Promise<Blob> {
  try {
    const bitmap = await createImageBitmap(file);
    const scale = Math.min(1, 640 / Math.max(bitmap.width, bitmap.height));
    const canvas = document.createElement('canvas');
    canvas.width = Math.round(bitmap.width * scale); canvas.height = Math.round(bitmap.height * scale);
    canvas.getContext('2d')!.drawImage(bitmap, 0, 0, canvas.width, canvas.height);
    return await new Promise<Blob>((ok, no) => canvas.toBlob((b) => (b ? ok(b) : no(new Error('atErrSelfie'))), 'image/jpeg', 0.8));
  } catch { return file; }
}

const STATUS_KEY: Record<AttendanceDay['status'], Key> = { OPEN: 'atOpen', CLOSED: 'atClosed', FLAGGED: 'atFlaggedState', CONFIRMED: 'atConfirmed' };

export function Attendance({ lang, permissions }: { lang: Lang; permissions: readonly string[] }) {
  const manager = permissions.includes('ROSTER_MANAGE');
  return (
    <div className="stack">
      <Mine lang={lang} />
      <Payslips lang={lang} />
      {manager && <Flagged lang={lang} />}
      {manager && <DayView lang={lang} />}
      {manager && <Place lang={lang} />}
    </div>
  );
}

function Mine({ lang }: { lang: Lang }) {
  const [me, setMe] = useState<MyAttendance | null>(null);
  const [photo, setPhoto] = useState<File | null>(null);
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState<Msg>(null);
  const punchId = useRef(newPunchId());
  const id = useId();
  const load = useCallback(() => { getMyAttendance().then((r) => setMe(r.data as MyAttendance)).catch((x) => setMsg({ ok: false, text: attendanceProblem(x, lang) })); }, [lang]);
  useEffect(load, [load]);
  if (!me) return null;
  const kind = me.open ? 'OUT' : 'IN';
  const go = async () => {
    setBusy(true); setMsg(null);
    try {
      if (me.selfieRequired && !photo) throw new Error('atErrSelfie');
      const fix = await locate();
      const selfie = photo ? await shrink(photo) : undefined;
      const r = await punchAttendance({ kind, latitude: fix.latitude, longitude: fix.longitude, accuracyM: fix.accuracy, uploadId: punchId.current }, selfie ? { selfie } : {});
      setMe(r.data as MyAttendance); setPhoto(null); punchId.current = newPunchId();
      setMsg({ ok: true, text: t(kind === 'IN' ? 'atInDone' : 'atOutDone', lang) });
    } catch (x) { setMsg({ ok: false, text: attendanceProblem(x, lang) }); }
    finally { setBusy(false); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('atMine', lang)}</h2>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      {!me.onStaff ? <p className="muted">{t('roErrNotStaff', lang)}</p> : !me.placeSet ? <p className="notice">{t('atErrPlace', lang)}</p> : <>
        <p>{me.open
          ? <>{fill(t('atInSince', lang), { time: istClock(me.open.inAt) })}{me.open.dutyText ? ` · ${me.open.dutyText}` : ''} <span className="pill">{t(STATUS_KEY[me.open.status], lang)}</span></>
          : t('atNotIn', lang)}</p>
        {me.open?.status === 'FLAGGED' ? <p className="notice">{t('atErrFlagged', lang)}</p> : <>
          <div className="field"><label htmlFor={`${id}-p`}>{t(me.selfieRequired ? 'atSelfie' : 'atSelfieOptional', lang)}</label>
            <input id={`${id}-p`} type="file" accept="image/*" capture="user" onChange={(e) => { setPhoto(e.target.files?.[0] ?? null); punchId.current = newPunchId(); }} /></div>
          <p className="small">{t('atLocationNote', lang)}</p>
          <div className="actions"><button type="button" className="btn primary" disabled={busy} onClick={() => void go()}>{t(kind === 'IN' ? 'atCheckIn' : 'atCheckOut', lang)}</button></div>
        </>}
        {me.recent.length > 0 && (
          <ul className="note-versions" aria-label={t('atRecent', lang)}>
            {me.recent.map((d) => <li key={d.id}><span>{d.day} · {istClock(d.inAt)}–{d.outAt ? istClock(d.outAt) : '…'} · {worked(d.minutes, lang)} ·
              {' '}<span className="pill">{t(STATUS_KEY[d.status], lang)}</span>{d.confirmedName ? ` · ${fill(t('atConfirmedBy', lang), { name: d.confirmedName })}` : ''}</span></li>)}
          </ul>)}
      </>}
    </section>
  );
}

function Flagged({ lang }: { lang: Lang }) {
  const [list, setList] = useState<AttendanceDay[]>([]);
  const [msg, setMsg] = useState<Msg>(null);
  const id = useId();
  const load = useCallback(() => { listFlaggedAttendance().then((r) => setList(r.data as AttendanceDay[])).catch(() => setList([])); }, []);
  useEffect(load, [load]);
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('atFlagged', lang)}</h2>
      <p className="muted">{t('atFlaggedLead', lang)}</p>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      {list.length === 0 ? <p className="muted">{t('atNoFlagged', lang)}</p> : (
        <ul className="note-versions" aria-label={t('atFlagged', lang)}>
          {list.map((d) => <ConfirmRow key={d.id} lang={lang} d={d} onDone={(text) => { setMsg({ ok: true, text }); load(); }} onFail={(x) => setMsg({ ok: false, text: attendanceProblem(x, lang) })} />)}
        </ul>)}
    </section>
  );
}

function ConfirmRow({ lang, d, onDone, onFail }: { lang: Lang; d: AttendanceDay; onDone: (t: string) => void; onFail: (x: unknown) => void }) {
  const end = new Date(new Date(d.expectedEnd).getTime() + 5.5 * 3_600_000).toISOString().slice(0, 16);
  const [f, setF] = useState({ out: end, note: '' });
  const id = useId();
  const save = async (e: FormEvent) => {
    e.preventDefault();
    const out = istInstant(f.out);
    if (!out) return onFail(new Error('atErrEnd'));
    if (f.note.trim().length < 2) return onFail(new Error('roErrReason'));
    try { await confirmAttendance(d.id, { outAt: out, note: f.note.trim() }); onDone(fill(t('atConfirmDone', lang), { name: d.staffName })); } catch (x) { onFail(x); }
  };
  return (
    <li><form className="stack" noValidate onSubmit={(e) => void save(e)} aria-label={fill(t('atConfirmFor', lang), { name: d.staffName, day: d.day })}>
      <span><strong>{d.staffName}</strong> · {d.day}{d.dutyText ? ` · ${d.dutyText}` : ''} · {fill(t('atInSince', lang), { time: istClock(d.inAt) })} · {t('atNoOut', lang)}</span>
      <div className="rx-grid">
        <div className="field"><label htmlFor={`${id}-o`}>{t('atLeftAt', lang)}</label><input id={`${id}-o`} type="datetime-local" value={f.out} onChange={(e) => setF({ ...f, out: e.target.value })} /></div>
        <div className="field"><label htmlFor={`${id}-n`}>{t('atHowKnown', lang)}</label><input id={`${id}-n`} maxLength={200} value={f.note} onChange={(e) => setF({ ...f, note: e.target.value })} /></div>
      </div>
      <div className="actions"><button type="submit" className="btn">{fill(t('atConfirm', lang), { name: d.staffName })}</button></div>
    </form></li>
  );
}

function DayView({ lang }: { lang: Lang }) {
  const [day, setDay] = useState(todayIst());
  const [list, setList] = useState<AttendanceDay[]>([]);
  const id = useId();
  useEffect(() => { listAttendance({ day }).then((r) => setList(r.data as AttendanceDay[])).catch(() => setList([])); }, [day]);
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('atDay', lang)}</h2>
      <div className="field"><label htmlFor={`${id}-d`}>{t('atDate', lang)}</label><input id={`${id}-d`} type="date" value={day} onChange={(e) => setDay(e.target.value)} /></div>
      {list.length === 0 ? <p className="muted">{t('atNone', lang)}</p> : (
        <div className="table-wrap" tabIndex={0}><table className="table" aria-label={t('atDay', lang)}>
          <thead><tr><th>{t('roPerson', lang)}</th><th>{t('roShift', lang)}</th><th>{t('atIn', lang)}</th><th>{t('atOut', lang)}</th><th>{t('atWorked', lang)}</th><th>{t('atState', lang)}</th></tr></thead>
          <tbody>{list.map((d) => <tr key={d.id}><td>{d.staffName}</td><td>{d.dutyText ?? '—'}</td>
            <td>{istClock(d.inAt)} ({fill(t('atMetres', lang), { m: String(d.punches[0]?.distanceM ?? 0) })})</td><td>{d.outAt ? istClock(d.outAt) : '—'}</td>
            <td>{worked(d.minutes, lang)}</td><td><span className="pill">{t(STATUS_KEY[d.status], lang)}</span>{d.confirmNote ? ` ${d.confirmNote}` : ''}</td></tr>)}</tbody>
        </table></div>)}
    </section>
  );
}

function Place({ lang }: { lang: Lang }) {
  const [s, setS] = useState<AttendanceSetting | null>(null);
  const [f, setF] = useState({ lat: '', lng: '', radius: '150', accuracy: '100', selfie: true });
  const [msg, setMsg] = useState<Msg>(null);
  const id = useId();
  useEffect(() => {
    getAttendanceSetting().then((r) => {
      const v = r.data as AttendanceSetting; setS(v);
      setF({ lat: v.latitude ?? '', lng: v.longitude ?? '', radius: String(v.radiusM), accuracy: String(v.maxAccuracyM), selfie: v.selfieRequired });
    }).catch(() => setS(null));
  }, []);
  if (!s) return null;
  const here = async () => {
    try { const fix = await locate(); setF({ ...f, lat: fix.latitude.toFixed(6), lng: fix.longitude.toFixed(6) }); }
    catch (x) { setMsg({ ok: false, text: attendanceProblem(x, lang) }); }
  };
  const save = async (e: FormEvent) => {
    e.preventDefault();
    const lat = Number(f.lat), lng = Number(f.lng);
    if (!f.lat || !f.lng || Number.isNaN(lat) || Number.isNaN(lng) || Math.abs(lat) > 90 || Math.abs(lng) > 180) { setMsg({ ok: false, text: t('atErrPlaceInput', lang) }); return; }
    try {
      const v = (await saveAttendanceSetting({ latitude: lat, longitude: lng, radiusM: Number(f.radius), maxAccuracyM: Number(f.accuracy), selfieRequired: f.selfie, version: s.version })).data as AttendanceSetting;
      setS(v); setMsg({ ok: true, text: t('saved', lang) });
    } catch (x) { setMsg({ ok: false, text: attendanceProblem(x, lang) }); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('atPlace', lang)}</h2>
      <p className="muted">{t('atPlaceLead', lang)}</p>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      <form className="stack lab-form" noValidate onSubmit={(e) => void save(e)} aria-label={t('atPlace', lang)}>
        <div className="rx-grid">
          <div className="field"><label htmlFor={`${id}-la`}>{t('atLat', lang)}</label><input id={`${id}-la`} inputMode="decimal" value={f.lat} onChange={(e) => setF({ ...f, lat: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-lo`}>{t('atLng', lang)}</label><input id={`${id}-lo`} inputMode="decimal" value={f.lng} onChange={(e) => setF({ ...f, lng: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-r`}>{t('atRadius', lang)}</label><input id={`${id}-r`} inputMode="numeric" value={f.radius} onChange={(e) => setF({ ...f, radius: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-a`}>{t('atAccuracy', lang)}</label><input id={`${id}-a`} inputMode="numeric" value={f.accuracy} onChange={(e) => setF({ ...f, accuracy: e.target.value })} /></div>
        </div>
        <label className="choice"><input type="checkbox" checked={f.selfie} onChange={(e) => setF({ ...f, selfie: e.target.checked })} /> {t('atSelfieRule', lang)}</label>
        <div className="actions">
          <button type="button" className="btn ghost" onClick={() => void here()}>{t('atUseHere', lang)}</button>
          <button type="submit" className="btn">{t('atSavePlace', lang)}</button>
        </div>
      </form>
    </section>
  );
}

/** DEV-079: my approved payslips (the WhatsApp message says where to find them). */
function Payslips({ lang }: { lang: Lang }) {
  const [list, setList] = useState<Payslip[]>([]);
  const id = useId();
  useEffect(() => { listMyPayslips().then((r) => setList(r.data as Payslip[])).catch(() => setList([])); }, []);
  if (list.length === 0) return null;
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('pyMine', lang)}</h2>
      <ul className="note-versions" aria-label={t('pyMine', lang)}>
        {list.map((p) => <li key={p.id}><span><strong>{monthName(p.month, lang)}</strong> · {fill(t('pySlipLine', lang), { days: `${p.payableDays}/${p.divisor}`,
          gross: inr(p.gross), pf: inr(p.pf), esi: inr(p.esi), pt: inr(p.pt), tds: inr(p.tds), net: inr(p.net) })}</span></li>)}
      </ul>
    </section>
  );
}

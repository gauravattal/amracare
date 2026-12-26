// DEV-051 the In-patients screen (handbook 9ak): who is admitted at the branch now, in which bed; admit a patient to a
// free bed and move them to another (PATIENT_REGISTER or BED_MANAGE); change the doctor or expected discharge
// (also DISCHARGE_SIGN). The old bed goes to cleaning; the board on Ward & nursing shows it.
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import {
  admitPatient, changeAdmission, getBedBoard, listAdmissions, listDoctors, transferPatient,
  type Admission, type BedBoard, type Doctor, type PatientSummary,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';
import { PatientSearch } from '../reception/Reception';
import { todayIst } from '../schedules/schedules';
import { PatientChart } from './Chart';
import { canSeeBill, LowDeposits, RunningBillScreen } from './RunningBill';
import { CoverageSummary } from '../claims/Coverage';
import { DischargeScreen } from './Discharge';
import { FinalBillScreen, FinalBillsWaiting } from './FinalBill';
import { admissionProblem, dayOfStay, freeBeds, istDateTime, type BedOption } from './admissions';

type Msg = { ok: boolean; text: string } | null;

export function InPatients({ lang, permissions }: { lang: Lang; permissions: readonly string[] }) {
  const canAdmit = permissions.includes('PATIENT_REGISTER') || permissions.includes('BED_MANAGE');
  const canChange = canAdmit || permissions.includes('DISCHARGE_SIGN');
  const [list, setList] = useState<Admission[] | null>(null);
  const [board, setBoard] = useState<BedBoard | null>(null);
  const [doctors, setDoctors] = useState<Doctor[]>([]);
  const [msg, setMsg] = useState<Msg>(null);
  const [chart, setChart] = useState<Admission | null>(null);
  const [bill, setBill] = useState<Admission | null>(null);
  const [leaving, setLeaving] = useState<Admission | null>(null);
  const [finalBill, setFinalBill] = useState<{ id: string; name: string; patientId: string } | null>(null);
  const [stamp, setStamp] = useState(0);
  const id = useId();
  const load = useCallback(() => {
    listAdmissions().then((r) => setList(r.data as Admission[])).catch((x) => { setList([]); setMsg({ ok: false, text: admissionProblem(x, lang) }); });
    getBedBoard().then((r) => setBoard(r.data as BedBoard)).catch(() => setBoard(null));
  }, [lang]);
  useEffect(load, [load]);
  useEffect(() => { if (!bill && !finalBill && !leaving) setStamp((n) => n + 1); }, [bill, finalBill, leaving]);
  useEffect(() => { listDoctors().then((r) => setDoctors((r.data as Doctor[]).filter((d) => d.active))).catch(() => setDoctors([])); }, []);
  const beds = freeBeds(board, t('wbDay', lang));
  const done = (text: string) => { setMsg({ ok: true, text }); load(); };
  if (finalBill) return <FinalBillScreen lang={lang} admissionId={finalBill.id} patientId={finalBill.patientId} patientName={finalBill.name} permissions={permissions} onClose={() => { setFinalBill(null); load(); }} />;   // DEV-060
  if (leaving) return <DischargeScreen lang={lang} admission={leaving} onClose={() => { setLeaving(null); load(); }} />;   // DEV-059
  if (bill) return <RunningBillScreen lang={lang} admission={bill} permissions={permissions} onClose={() => { setBill(null); load(); }} />;   // DEV-057
  if (chart) return <PatientChart lang={lang} admission={chart} permissions={permissions} onClose={() => { setChart(null); load(); }} />;   // DEV-053

  return (
    <>
      <h1>{t('inpatients', lang)}</h1>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      {canSeeBill(permissions) && <LowDeposits lang={lang} stamp={stamp} />}
      {permissions.includes('BILL_CREATE') && <FinalBillsWaiting key={stamp} lang={lang} onOpen={(w) => setFinalBill({ id: w.admissionId, name: w.patientName, patientId: w.patientId })} />}
      {canAdmit && <AdmitPanel lang={lang} beds={beds} doctors={doctors} onAdmitted={(a) => done(fill(t('ipAdmitted', lang), { name: a.patientName, number: a.number, bed: a.currentStay?.bedCode ?? '' }))} />}
      <section className="panel stack wide" aria-labelledby={`${id}-h`}>
        <h2 id={`${id}-h`}>{fill(t('ipNow', lang), { n: list?.length ?? 0 })}</h2>
        {list === null ? null : list.length === 0 ? <p className="muted">{t('ipNone', lang)}</p> : (
          <ul className="note-versions" aria-labelledby={`${id}-h`}>
            {list.map((a) => <AdmissionRow key={a.id} lang={lang} a={a} beds={beds} doctors={doctors} canMove={canAdmit} canChange={canChange} onChart={permissions.includes('PATIENT_READ_CLINICAL') ? () => setChart(a) : undefined}
              onBill={canSeeBill(permissions) ? () => setBill(a) : undefined}
              onDischarge={permissions.includes('DISCHARGE_SIGN') ? () => setLeaving(a) : undefined}
              onDone={done} onError={(x) => setMsg({ ok: false, text: admissionProblem(x, lang) })} />)}
          </ul>
        )}
      </section>
    </>
  );
}

function BedSelect({ lang, id, beds, value, onChange }: { lang: Lang; id: string; beds: BedOption[]; value: string; onChange: (v: string) => void }) {
  const wards = [...new Set(beds.map((b) => b.ward))];
  return (
    <select id={id} value={value} onChange={(e) => onChange(e.target.value)}>
      <option value="">{beds.length ? t('wbChoose', lang) : t('ipNoFreeBeds', lang)}</option>
      {wards.map((w) => <optgroup key={w} label={w}>{beds.filter((b) => b.ward === w).map((b) => <option key={b.id} value={b.id}>{b.label}</option>)}</optgroup>)}
    </select>
  );
}

function AdmitPanel({ lang, beds, doctors, onAdmitted }: { lang: Lang; beds: BedOption[]; doctors: Doctor[]; onAdmitted: (a: Admission) => void }) {
  const [query, setQuery] = useState('');
  const [patient, setPatient] = useState<PatientSummary | null>(null);
  const [f, setF] = useState({ bed: '', doctor: '', reason: '', expected: '' });
  const [err, setErr] = useState('');
  const id = useId();
  const save = async (e: FormEvent) => {
    e.preventDefault();
    if (!patient || !f.bed || !f.doctor || f.reason.trim().length < 3) { setErr(t('ipNeed', lang)); return; }
    try {
      const a = (await admitPatient({ patientId: patient.id, bedId: f.bed, doctorId: f.doctor, reason: f.reason.trim(), expectedDischargeOn: f.expected || undefined })).data as Admission;
      setPatient(null); setQuery(''); setF({ bed: '', doctor: '', reason: '', expected: '' }); setErr('');
      onAdmitted(a);
    } catch (x) { setErr(admissionProblem(x, lang)); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('ipAdmit', lang)}</h2>
      {!patient ? (
        <PatientSearch lang={lang} query={query} setQuery={setQuery} label={t('findPatient', lang)}
          action={(p) => <button type="button" className="btn ghost" onClick={() => setPatient(p)}>{fill(t('ipAdmitThis', lang), { name: p.fullName })}</button>} />
      ) : (
        <form className="stack lab-form" noValidate onSubmit={(e) => void save(e)} aria-label={fill(t('ipAdmitThis', lang), { name: patient.fullName })}>
          <p><strong>{patient.fullName}</strong> · {patient.number} <button type="button" className="btn ghost" onClick={() => setPatient(null)}>{t('ipOtherPatient', lang)}</button></p>
          <CoverageSummary lang={lang} patientId={patient.id} />   {/* DEV-070 */}
          <div className="rx-grid">
            <div className="field"><label htmlFor={`${id}-b`}>{t('wbBed', lang)}</label><BedSelect lang={lang} id={`${id}-b`} beds={beds} value={f.bed} onChange={(v) => setF({ ...f, bed: v })} /></div>
            <div className="field"><label htmlFor={`${id}-d`}>{t('ipDoctor', lang)}</label>
              <select id={`${id}-d`} value={f.doctor} onChange={(e) => setF({ ...f, doctor: e.target.value })}>
                <option value="">{t('wbChoose', lang)}</option>{doctors.map((d) => <option key={d.id} value={d.id}>{d.fullName}</option>)}</select></div>
            <div className="field"><label htmlFor={`${id}-x`}>{t('ipExpected', lang)}</label><input id={`${id}-x`} type="date" min={todayIst()} value={f.expected} onChange={(e) => setF({ ...f, expected: e.target.value })} /></div>
          </div>
          <div className="field"><label htmlFor={`${id}-r`}>{t('ipReason', lang)}</label><input id={`${id}-r`} maxLength={500} value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} /></div>
          {err && <p role="alert" className="notice">{err}</p>}
          <div className="actions"><button type="submit" className="btn">{t('ipAdmitButton', lang)}</button></div>
        </form>
      )}
    </section>
  );
}

function AdmissionRow({ lang, a, beds, doctors, canMove, canChange, onChart, onBill, onDischarge, onDone, onError }: {
  lang: Lang; a: Admission; beds: BedOption[]; doctors: Doctor[]; canMove: boolean; canChange: boolean; onChart?: () => void; onBill?: () => void; onDischarge?: () => void; onDone: (text: string) => void; onError: (x: unknown) => void;
}) {
  const [mode, setMode] = useState<'' | 'move' | 'change'>('');
  const [to, setTo] = useState({ bed: '', note: '' });
  const [ch, setCh] = useState({ doctor: a.doctorId, expected: a.expectedDischargeOn ?? '' });
  const id = useId();
  const s = a.currentStay;
  const move = async (e: FormEvent) => {
    e.preventDefault();
    if (!to.bed) return;
    try {
      const r = (await transferPatient(a.id, { bedId: to.bed, note: to.note.trim() || undefined, version: a.version })).data as Admission;
      setMode(''); onDone(fill(t('ipMoved', lang), { name: a.patientName, from: s?.bedCode ?? '', to: r.currentStay?.bedCode ?? '' }));
    } catch (x) { onError(x); }
  };
  const change = async (e: FormEvent) => {
    e.preventDefault();
    try { await changeAdmission(a.id, { doctorId: ch.doctor, expectedDischargeOn: ch.expected || undefined, version: a.version }); setMode(''); onDone(t('savedChanges', lang)); }
    catch (x) { onError(x); }
  };
  return (
    <li aria-label={`${a.patientName}, ${a.number}`}>
      <div><strong>{a.patientName}</strong> · {a.patientMrn} · {a.number}</div>
      <div>{s ? `${s.wardName} · ${t('wbBed', lang)} ${s.bedCode} (${s.bedClassName})` : ''} · {a.doctorName}</div>
      <div className="muted">{fill(t('ipSince', lang), { when: istDateTime(a.admittedAt, lang), day: dayOfStay(a.admittedAt) })}
        {a.expectedDischargeOn ? ` · ${fill(t('wbExpected', lang), { date: a.expectedDischargeOn })}` : ''} · {a.reason}</div>
      {a.stays.length > 1 && <div className="muted small">{t('ipBeds', lang)}: {a.stays.map((x) => x.bedCode).join(' → ')}</div>}
      <div className="actions">
        {onChart && <button type="button" className="btn" onClick={onChart}>{fill(t('mrOpenChart', lang), { name: a.patientName })}</button>}
        {onBill && <button type="button" className="btn ghost" onClick={onBill}>{fill(t('rbOpen', lang), { name: a.patientName })}</button>}
        {onDischarge && <button type="button" className="btn ghost" onClick={onDischarge}>{fill(t('dcOpenScreen', lang), { name: a.patientName })}</button>}
        {canMove && <button type="button" className="btn ghost" aria-expanded={mode === 'move'} onClick={() => setMode(mode === 'move' ? '' : 'move')}>{fill(t('ipMove', lang), { name: a.patientName })}</button>}
        {canChange && <button type="button" className="btn ghost" aria-expanded={mode === 'change'} onClick={() => setMode(mode === 'change' ? '' : 'change')}>{fill(t('ipChange', lang), { name: a.patientName })}</button>}
      </div>
      {mode === 'move' && (
        <form className="stack lab-form" noValidate onSubmit={(e) => void move(e)} aria-label={fill(t('ipMove', lang), { name: a.patientName })}>
          <div className="rx-grid">
            <div className="field"><label htmlFor={`${id}-b`}>{t('ipToBed', lang)}</label><BedSelect lang={lang} id={`${id}-b`} beds={beds} value={to.bed} onChange={(v) => setTo({ ...to, bed: v })} /></div>
            <div className="field"><label htmlFor={`${id}-n`}>{t('ipNote', lang)}</label><input id={`${id}-n`} maxLength={300} value={to.note} onChange={(e) => setTo({ ...to, note: e.target.value })} /></div>
          </div>
          <p className="muted small">{t('ipMoveHint', lang)}</p>
          <div className="actions"><button type="submit" className="btn" disabled={!to.bed}>{t('ipMoveButton', lang)}</button></div>
        </form>
      )}
      {mode === 'change' && (
        <form className="stack lab-form" noValidate onSubmit={(e) => void change(e)} aria-label={fill(t('ipChange', lang), { name: a.patientName })}>
          <div className="rx-grid">
            <div className="field"><label htmlFor={`${id}-d`}>{t('ipDoctor', lang)}</label>
              <select id={`${id}-d`} value={ch.doctor} onChange={(e) => setCh({ ...ch, doctor: e.target.value })}>
                {!doctors.some((d) => d.id === a.doctorId) && <option value={a.doctorId}>{a.doctorName}</option>}
                {doctors.map((d) => <option key={d.id} value={d.id}>{d.fullName}</option>)}</select></div>
            <div className="field"><label htmlFor={`${id}-x`}>{t('ipExpected', lang)}</label><input id={`${id}-x`} type="date" min={todayIst()} value={ch.expected} onChange={(e) => setCh({ ...ch, expected: e.target.value })} /></div>
          </div>
          <div className="actions"><button type="submit" className="btn">{t('save', lang)}</button></div>
        </form>
      )}
    </li>
  );
}

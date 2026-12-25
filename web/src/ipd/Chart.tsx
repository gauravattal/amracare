// DEV-053 an in-patient's chart (handbook 9am): the patient banner (EC-22), the printable wristband with its QR, the
// ward vitals chart, and the medicine round, where a nurse scans the wristband before giving a dose. Doctors order and
// stop medicines here. Opened from In-patients by staff who may read clinical records.
import QRCode from 'qrcode';
import { useCallback, useEffect, useId, useRef, useState, type FormEvent } from 'react';
import {
  getMedicineRound, listPatientVitals, orderWardMedicine, recordDose, recordVitals, stopWardMedicine,
  type Admission, type MedDoseStatus as DoseStatus, type MedOrderFrequency as MedFrequency, type MedicineRound, type MedOrderRoute as MedRoute, type MedOrder as Order, type Reading, type DoseSlot as Slot,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';
import { todayIst } from '../schedules/schedules';
import { dayOfStay } from './admissions';
import { BedDaysPanel, ConsumablesPanel } from './Consumables';
import { FREQ_KEY, istTime, polyline, recordable, roundProblem, series, shiftDay, SLOT_KEY } from './round';

type Msg = { ok: boolean; text: string } | null;
const ROUTES: readonly MedRoute[] = ['ORAL', 'IV', 'IM', 'SC', 'SUBLINGUAL', 'INHALED', 'TOPICAL', 'RECTAL', 'NASAL', 'EYE', 'EAR', 'OTHER'];
const FREQS: readonly MedFrequency[] = ['OD', 'BD', 'TDS', 'QID', 'HS', 'Q4H', 'Q6H', 'Q8H', 'STAT', 'SOS'];
const STATUSES: readonly DoseStatus[] = ['GIVEN', 'HELD', 'REFUSED', 'NOT_AVAILABLE'];

export function PatientChart({ lang, admission, permissions, onClose }: { lang: Lang; admission: Admission; permissions: readonly string[]; onClose: () => void }) {
  const canOrder = permissions.includes('PRESCRIPTION_WRITE');
  const canGive = permissions.includes('BED_MANAGE') && permissions.includes('PATIENT_READ_CLINICAL');
  const canVitals = permissions.includes('VITALS_WRITE');
  return (
    <>
      <PatientBanner lang={lang} a={admission} onClose={onClose} />
      <VitalsPanel lang={lang} a={admission} canRecord={canVitals} />
      <RoundPanel lang={lang} a={admission} canOrder={canOrder} canGive={canGive} />
      {permissions.includes('BED_MANAGE') && <ConsumablesPanel lang={lang} a={admission} />}
      {(permissions.includes('BED_MANAGE') || permissions.includes('BILL_CREATE')) && <BedDaysPanel lang={lang} a={admission} />}
    </>
  );
}

/** EC-22: who this is, on every part of the chart: name, age and sex, UHID, IP number, bed. */
function PatientBanner({ lang, a, onClose }: { lang: Lang; a: Admission; onClose: () => void }) {
  const [svg, setSvg] = useState('');
  const code = `AMRW1:${a.number}`;
  useEffect(() => { void QRCode.toString(code, { type: 'svg', errorCorrectionLevel: 'M', margin: 1 }).then(setSvg); }, [code]);
  const print = () => {
    document.body.classList.add('printing-band');
    const done = () => { document.body.classList.remove('printing-band'); window.removeEventListener('afterprint', done); };
    window.addEventListener('afterprint', done);
    window.print();
  };
  const s = a.currentStay;
  const age = [a.patientAge != null ? `${a.patientAge} ${t('years', lang)}` : '', a.patientSex ? t(`sex${a.patientSex}` as never, lang) : ''].filter(Boolean).join(' · ');
  return (
    <section className="panel patient-banner" aria-label={t('mrBanner', lang)}>
      <div className="banner-id">
        <span className="banner-initials" aria-hidden="true">{a.patientName.split(/\s+/).map((w) => w[0]).slice(0, 2).join('')}</span>
        <div>
          <h1 className="banner-name">{a.patientName}</h1>
          <p>{age} · {t('mrUhid', lang)} <strong>{a.patientMrn}</strong> · {a.number}</p>
          <p className="muted">{s ? `${s.wardName} · ${t('wbBed', lang)} ${s.bedCode}` : ''} · {a.doctorName} · {fill(t('ipSince', lang), { when: a.admittedAt.slice(0, 10), day: dayOfStay(a.admittedAt) })}</p>
        </div>
      </div>
      <div className="actions">
        <button type="button" className="btn ghost" onClick={print}>{t('mrPrintBand', lang)}</button>
        <button type="button" className="btn ghost" onClick={onClose}>{t('mrBack', lang)}</button>
      </div>
      <div className="wristband" aria-hidden="true">
        <span className="wristband-qr" dangerouslySetInnerHTML={{ __html: svg }} />
        <span><strong>{a.patientName}</strong><br />{age}<br />{a.patientMrn} · {a.number}</span>
      </div>
    </section>
  );
}

function Spark({ label, points, unit }: { label: string; points: { at: string; value: number }[]; unit: string }) {
  const last = points.at(-1);
  return (
    <figure className="spark">
      <figcaption>{label}{last ? `: ${last.value} ${unit} (${istTime(last.at)})` : ''}</figcaption>
      <svg viewBox="0 0 160 40" width="160" height="40" role="img" aria-label={`${label}: ${points.map((p) => p.value).join(', ')}`}>
        <polyline points={polyline(points, 160, 40)} fill="none" stroke="currentColor" strokeWidth="2" />
      </svg>
    </figure>
  );
}

function VitalsPanel({ lang, a, canRecord }: { lang: Lang; a: Admission; canRecord: boolean }) {
  const [readings, setReadings] = useState<Reading[]>([]);
  const [f, setF] = useState({ temp: '', pulse: '', sys: '', dia: '', spo2: '', rr: '' });
  const [msg, setMsg] = useState<Msg>(null);
  const id = useId();
  const load = useCallback(() => { listPatientVitals(a.patientId, { limit: 100 }).then((r) => setReadings(r.data as Reading[])).catch(() => setReadings([])); }, [a.patientId]);
  useEffect(load, [load]);
  const n = (v: string) => (v.trim() === '' ? undefined : Number(v));
  const save = async (e: FormEvent) => {
    e.preventDefault();
    try {
      await recordVitals({ patientId: a.patientId, temperatureC: n(f.temp), pulse: n(f.pulse), systolic: n(f.sys), diastolic: n(f.dia), spo2: n(f.spo2), respiratoryRate: n(f.rr) });
      setF({ temp: '', pulse: '', sys: '', dia: '', spo2: '', rr: '' }); setMsg({ ok: true, text: t('mrVitalsSaved', lang) }); load();
    } catch { setMsg({ ok: false, text: t('mrVitalsError', lang) }); }
  };
  const since = a.admittedAt;
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('mrVitals', lang)}</h2>
      <div className="sparks">
        <Spark label={t('mrTemp', lang)} unit="°C" points={series(readings, since, (r) => (r.temperatureC == null ? undefined : Number(r.temperatureC)))} />
        <Spark label={t('mrPulse', lang)} unit="/min" points={series(readings, since, (r) => r.pulse)} />
        <Spark label={t('mrSys', lang)} unit="mmHg" points={series(readings, since, (r) => r.systolic)} />
        <Spark label="SpO₂" unit="%" points={series(readings, since, (r) => r.spo2)} />
      </div>
      {canRecord && (
        <form className="stack lab-form" noValidate onSubmit={(e) => void save(e)} aria-label={t('mrRecordVitals', lang)}>
          <div className="rx-grid">
            {([['temp', t('mrTemp', lang) + ' °C'], ['pulse', t('mrPulse', lang)], ['sys', t('mrSys', lang)], ['dia', t('mrDia', lang)], ['spo2', 'SpO₂ %'], ['rr', t('mrRr', lang)]] as const).map(([k, label]) => (
              <div className="field" key={k}><label htmlFor={`${id}-${k}`}>{label}</label>
                <input id={`${id}-${k}`} inputMode="decimal" value={f[k]} onChange={(e) => setF({ ...f, [k]: e.target.value })} /></div>
            ))}
          </div>
          {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
          <div className="actions"><button type="submit" className="btn">{t('mrRecordVitals', lang)}</button></div>
        </form>
      )}
    </section>
  );
}

function RoundPanel({ lang, a, canOrder, canGive }: { lang: Lang; a: Admission; canOrder: boolean; canGive: boolean }) {
  const [day, setDay] = useState(todayIst());
  const [round, setRound] = useState<MedicineRound | null>(null);
  const [msg, setMsg] = useState<Msg>(null);
  const [open, setOpen] = useState<{ order: Order; slot: Slot | null } | null>(null);
  const id = useId();
  useEffect(() => { getMedicineRound(a.id, { day }).then((r) => setRound(r.data as MedicineRound)).catch((x) => setMsg({ ok: false, text: roundProblem(x, lang) })); }, [a.id, day, lang]);
  const updated = (r: MedicineRound, text: string) => { setRound(r); setOpen(null); setMsg({ ok: true, text }); };
  return (
    <section className="panel stack wide" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('mrRound', lang)}</h2>
      <div className="actions" role="group" aria-label={t('mrDay', lang)}>
        <button type="button" className="btn ghost" onClick={() => setDay(shiftDay(day, -1))}>{t('mrPrevDay', lang)}</button>
        <strong>{day}</strong>
        <button type="button" className="btn ghost" onClick={() => setDay(shiftDay(day, 1))}>{t('mrNextDay', lang)}</button>
      </div>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      {round && (round.orders.length === 0 ? <p className="muted">{t('mrNoOrders', lang)}</p> : (
        <ul className="note-versions">
          {round.orders.map((o) => (
            <li key={o.id} aria-label={o.drug}>
              <div><strong>{o.drug}</strong> · {o.dose} · {o.route} · {t(FREQ_KEY[o.frequency], lang)}{o.stoppedAt ? ` · ${fill(t('mrStoppedAt', lang), { reason: o.stopReason ?? '' })}` : ''}</div>
              {o.instructions && <div className="muted">{o.instructions}</div>}
              <ul className="slots" aria-label={fill(t('mrSlotsFor', lang), { drug: o.drug })}>
                {o.slots.map((s) => (
                  <li key={s.at} className={`slot slot-${s.state.toLowerCase()}`}>
                    {canGive && recordable(s.state)
                      ? <button type="button" className="btn ghost" onClick={() => setOpen({ order: o, slot: s })}>{istTime(s.at)} · {t(SLOT_KEY[s.state], lang)}</button>
                      : <span>{istTime(s.at)} · {s.dose ? `${t(`mr${s.dose.status}` as never, lang)}${s.dose.wristbandScanned ? ' ✓' : ''}` : t(SLOT_KEY[s.state], lang)}</span>}
                  </li>
                ))}
                {o.asNeeded.map((d) => <li key={d.id} className="slot slot-recorded"><span>{istTime(d.recordedAt)} · {t(`mr${d.status}` as never, lang)}</span></li>)}
              </ul>
              <div className="actions">
                {canGive && o.frequency === 'SOS' && !o.stoppedAt && <button type="button" className="btn ghost" onClick={() => setOpen({ order: o, slot: null })}>{fill(t('mrGiveSos', lang), { drug: o.drug })}</button>}
                {canOrder && !o.stoppedAt && <StopButton lang={lang} a={a} o={o} onDone={(r) => updated(r, fill(t('mrStopped', lang), { drug: o.drug }))} onError={(x) => setMsg({ ok: false, text: roundProblem(x, lang) })} />}
              </div>
              {open?.order.id === o.id && <DoseForm lang={lang} a={a} order={o} slot={open.slot} onDone={(r, text) => updated(r, text)} onCancel={() => setOpen(null)} />}
            </li>
          ))}
        </ul>
      ))}
      {canOrder && <OrderForm lang={lang} a={a} onDone={(r, drug) => { setDay(todayIst()); updated(r, fill(t('mrOrdered', lang), { drug })); }} />}
    </section>
  );
}

/** EC-22: the scanner types the wristband's code into the first box and presses Enter. */
function DoseForm({ lang, a, order, slot, onDone, onCancel }: { lang: Lang; a: Admission; order: Order; slot: Slot | null; onDone: (r: MedicineRound, text: string) => void; onCancel: () => void }) {
  const [band, setBand] = useState('');
  const [status, setStatus] = useState<DoseStatus>('GIVEN');
  const [noScan, setNoScan] = useState(false);
  const [reason, setReason] = useState('');
  const [note, setNote] = useState('');
  const [err, setErr] = useState('');
  const scanRef = useRef<HTMLInputElement>(null);
  const id = useId();
  useEffect(() => { scanRef.current?.focus(); }, []);
  const save = async (e: FormEvent) => {
    e.preventDefault();
    try {
      const r = (await recordDose(a.id, order.id, { slotAt: slot?.at, status, wristbandCode: noScan ? undefined : band.trim() || undefined,
        overrideReason: noScan ? reason.trim() || undefined : undefined, note: note.trim() || undefined })).data as MedicineRound;
      onDone(r, fill(t('mrDoseSaved', lang), { drug: order.drug, time: slot ? istTime(slot.at) : '' }));
    } catch (x) { setErr(roundProblem(x, lang)); setBand(''); scanRef.current?.focus(); }
  };
  const title = fill(t('mrDoseFor', lang), { drug: order.drug, time: slot ? istTime(slot.at) : t('mrNow', lang), name: a.patientName });
  return (
    <form className="stack lab-form" noValidate onSubmit={(e) => void save(e)} aria-label={title}>
      <h3 className="plain">{title}</h3>
      {!noScan && (
        <div className="field"><label htmlFor={`${id}-s`}>{t('mrScan', lang)}</label>
          <input id={`${id}-s`} ref={scanRef} autoComplete="off" value={band} onChange={(e) => setBand(e.target.value)} aria-describedby={`${id}-sh`} />
          <span id={`${id}-sh`} className="muted">{t('mrScanHint', lang)}</span></div>
      )}
      <div className="field"><label htmlFor={`${id}-st`}>{t('mrOutcome', lang)}</label>
        <select id={`${id}-st`} value={status} onChange={(e) => setStatus(e.target.value as DoseStatus)}>{STATUSES.map((s) => <option key={s} value={s}>{t(`mr${s}` as never, lang)}</option>)}</select></div>
      <label className="check"><input type="checkbox" checked={noScan} onChange={(e) => setNoScan(e.target.checked)} /> {t('mrCannotScan', lang)}</label>
      {noScan && <div className="field"><label htmlFor={`${id}-r`}>{t('mrWhyNoScan', lang)}</label><input id={`${id}-r`} maxLength={200} value={reason} onChange={(e) => setReason(e.target.value)} /></div>}
      <div className="field"><label htmlFor={`${id}-n`}>{status === 'GIVEN' ? t('mrNoteOptional', lang) : t('mrWhyNotGiven', lang)}</label><input id={`${id}-n`} maxLength={300} value={note} onChange={(e) => setNote(e.target.value)} /></div>
      {err && <p role="alert" className="notice">{err}</p>}
      <div className="actions"><button type="submit" className="btn">{t('mrSaveDose', lang)}</button><button type="button" className="btn ghost" onClick={onCancel}>{t('cancel', lang)}</button></div>
    </form>
  );
}

function StopButton({ lang, a, o, onDone, onError }: { lang: Lang; a: Admission; o: Order; onDone: (r: MedicineRound) => void; onError: (x: unknown) => void }) {
  const [asking, setAsking] = useState(false);
  const [reason, setReason] = useState('');
  const id = useId();
  if (!asking) return <button type="button" className="btn ghost" onClick={() => setAsking(true)}>{fill(t('mrStop', lang), { drug: o.drug })}</button>;
  return (
    <form className="stack" noValidate aria-label={fill(t('mrStop', lang), { drug: o.drug })}
      onSubmit={(e) => { e.preventDefault(); void stopWardMedicine(a.id, o.id, { reason: reason.trim() }).then((r) => onDone(r.data as MedicineRound)).catch(onError); }}>
      <label htmlFor={`${id}-r`}>{t('mrStopWhy', lang)}</label>
      <input id={`${id}-r`} maxLength={200} value={reason} onChange={(e) => setReason(e.target.value)} />
      <div className="actions"><button type="submit" className="btn">{t('mrStopButton', lang)}</button><button type="button" className="btn ghost" onClick={() => setAsking(false)}>{t('cancel', lang)}</button></div>
    </form>
  );
}

function OrderForm({ lang, a, onDone }: { lang: Lang; a: Admission; onDone: (r: MedicineRound, drug: string) => void }) {
  const [f, setF] = useState({ drug: '', dose: '', route: 'ORAL' as MedRoute, frequency: 'TDS' as MedFrequency, instructions: '' });
  const [err, setErr] = useState('');
  const id = useId();
  const save = async (e: FormEvent) => {
    e.preventDefault();
    if (f.drug.trim().length < 2 || !f.dose.trim()) { setErr(t('mrNeedOrder', lang)); return; }
    try {
      const r = (await orderWardMedicine(a.id, { drug: f.drug.trim(), dose: f.dose.trim(), route: f.route, frequency: f.frequency, instructions: f.instructions.trim() || undefined })).data as MedicineRound;
      const drug = f.drug.trim(); setF({ drug: '', dose: '', route: 'ORAL', frequency: 'TDS', instructions: '' }); setErr(''); onDone(r, drug);
    } catch (x) { setErr(roundProblem(x, lang)); }
  };
  return (
    <form className="stack lab-form" noValidate onSubmit={(e) => void save(e)} aria-label={t('mrOrder', lang)}>
      <h3 className="plain">{t('mrOrder', lang)}</h3>
      <div className="rx-grid">
        <div className="field"><label htmlFor={`${id}-d`}>{t('mrDrug', lang)}</label><input id={`${id}-d`} maxLength={120} value={f.drug} onChange={(e) => setF({ ...f, drug: e.target.value })} /></div>
        <div className="field"><label htmlFor={`${id}-q`}>{t('mrDose', lang)}</label><input id={`${id}-q`} maxLength={40} value={f.dose} onChange={(e) => setF({ ...f, dose: e.target.value })} /></div>
        <div className="field"><label htmlFor={`${id}-r`}>{t('mrRoute', lang)}</label>
          <select id={`${id}-r`} value={f.route} onChange={(e) => setF({ ...f, route: e.target.value as MedRoute })}>{ROUTES.map((x) => <option key={x} value={x}>{x}</option>)}</select></div>
        <div className="field"><label htmlFor={`${id}-f`}>{t('mrFrequency', lang)}</label>
          <select id={`${id}-f`} value={f.frequency} onChange={(e) => setF({ ...f, frequency: e.target.value as MedFrequency })}>{FREQS.map((x) => <option key={x} value={x}>{t(FREQ_KEY[x], lang)}</option>)}</select></div>
      </div>
      <div className="field"><label htmlFor={`${id}-i`}>{t('mrInstructions', lang)}</label><input id={`${id}-i`} maxLength={300} value={f.instructions} onChange={(e) => setF({ ...f, instructions: e.target.value })} /></div>
      {err && <p role="alert" className="notice">{err}</p>}
      <div className="actions"><button type="submit" className="btn">{t('mrOrderButton', lang)}</button></div>
    </form>
  );
}

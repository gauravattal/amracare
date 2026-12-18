// DEV-029 parts shared by triage and the doctor's desk: the vitals form, a reading with its flags, the flag chips.
import { useId, useState, type FormEvent } from 'react';
import { recordVitals, voidVitals, type Reading, type VitalFlag } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';
import { abnormal, emptyVitals, flagText, levelClass, tempText, toRequest, vitalsProblem, type TempUnit, type VitalsForm } from './vitals';

/** Chips for the out-of-range values only; "All in usual range" or "No vitals yet" otherwise. */
export function FlagChips({ lang, reading }: { lang: Lang; reading: Reading | undefined | null }) {
  if (!reading) return <span className="muted small">{t('noVitals', lang)}</span>;
  const flags = abnormal(reading);
  if (flags.length === 0) return <span className="flag ok">{t('allNormal', lang)}</span>;
  return <span className="flags">{flags.map((f) => <span key={f.measure} className={levelClass(f.level)}>{flagText(f, lang)}</span>)}</span>;
}

/** Every value of a reading with its usual range and level; "Entered in error" with a reason. */
export function ReadingTable({ lang, reading, onVoided, canVoid }: {
  lang: Lang; reading: Reading; canVoid: boolean; onVoided?: (r: Reading) => void;
}) {
  const [voiding, setVoiding] = useState(false);
  const [reason, setReason] = useState('');
  const [err, setErr] = useState<string | null>(null);
  const id = useId();
  const time = new Date(reading.recordedAt).toLocaleTimeString(lang === 'en' ? 'en-IN' : `${lang}-IN`, { hour: '2-digit', minute: '2-digit', timeZone: 'Asia/Kolkata' });
  const rows: VitalFlag[] = reading.assessment;
  const valueOf = (f: VitalFlag) => (f.measure === 'TEMPERATURE' && reading.temperatureC != null ? tempText(reading.temperatureC) : f.value);
  return (
    <div className="reading">
      <table className="vitals-table">
        <caption className="muted small">{fill(t('takenAt', lang), { time })}{reading.note ? ` · ${reading.note}` : ''}</caption>
        <thead><tr><th scope="col">{t('vMeasure', lang)}</th><th scope="col">{t('vValue', lang)}</th><th scope="col">{t('usualRange', lang)}</th><th scope="col">{t('vLevel', lang)}</th></tr></thead>
        <tbody>
          {rows.map((f) => (
            <tr key={f.measure} className={f.level === 'NORMAL' ? '' : 'out'}>
              <th scope="row">{t(`m${f.measure}` as Key, lang)}</th>
              <td className="mono">{valueOf(f)}</td>
              <td className="muted small">{f.usual}</td>
              <td><span className={levelClass(f.level)}>{t(`lv${f.level}` as Key, lang)}</span></td>
            </tr>
          ))}
          {reading.weightKg != null && reading.bmi == null && <tr><th scope="row">{t('vWeight', lang)}</th><td className="mono">{reading.weightKg}</td><td /><td /></tr>}
        </tbody>
      </table>
      {canVoid && !reading.voidedAt && (voiding ? (
        <form className="mini-form" noValidate aria-label={t('enteredInError', lang)} onSubmit={(e) => {
          e.preventDefault();
          if (!reason.trim()) { setErr(t('errReason', lang)); return; }
          voidVitals(reading.id, { reason: reason.trim() }).then((r) => onVoided?.(r.data as Reading)).catch((x) => setErr(vitalsProblem(x, lang)));
        }}>
          <div className="field"><label htmlFor={id}>{t('voidReason', lang)}</label>
            <input id={id} value={reason} onChange={(e) => setReason(e.target.value)} maxLength={300} lang={lang} /></div>
          {err && <p role="alert" className="notice">{err}</p>}
          <div className="actions">
            <button type="submit" className="btn">{t('enteredInError', lang)}</button>
            <button type="button" className="btn ghost" onClick={() => setVoiding(false)}>{t('cancel', lang)}</button>
          </div>
        </form>
      ) : <button type="button" className="btn ghost" onClick={() => setVoiding(true)}>{t('enteredInError', lang)}</button>)}
    </div>
  );
}

const UNIT_KEY = 'amracare.tempUnit';
const savedUnit = (): TempUnit => { try { return localStorage.getItem(UNIT_KEY) === 'C' ? 'C' : 'F'; } catch { return 'F'; } };

export function VitalsEntry({ lang, patientId, tokenId, name, onSaved, onCancel }: {
  lang: Lang; patientId: string; tokenId?: string; name: string; onSaved: (r: Reading) => void; onCancel: () => void;
}) {
  const [f, setF] = useState<VitalsForm>(() => emptyVitals(savedUnit()));
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState(false);
  const id = useId();
  const set = (k: keyof VitalsForm) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value });
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const r = toRequest(f, patientId, tokenId, lang);
    if (!r.ok) { setErrors(r.errors as Record<string, string>); return; }
    setErrors({}); setBusy(true);
    try {
      const res = await recordVitals(r.body);
      try { localStorage.setItem(UNIT_KEY, f.unit); } catch { /* private mode */ }
      onSaved(res.data as Reading);
    } catch (x) {
      setErrors({ form: vitalsProblem(x, lang) });
    } finally {
      setBusy(false);
    }
  };
  const field = (k: 'temp' | 'pulse' | 'resp' | 'sys' | 'dia' | 'spo2' | 'weight' | 'height' | 'glucose' | 'pain', label: Key) => (
    <div className="field">
      <label htmlFor={`${id}-${k}`}>{t(label, lang)}</label>
      <input id={`${id}-${k}`} inputMode="decimal" value={f[k]} onChange={set(k)} aria-invalid={!!errors[k]}
        aria-describedby={errors[k] ? `${id}-${k}-err` : undefined} />
      {errors[k] && <p id={`${id}-${k}-err`} className="field-error">{errors[k]}</p>}
    </div>
  );
  return (
    <form className="vitals-form panel" noValidate aria-label={`${t('recordVitals', lang)}: ${name}`} onSubmit={(e) => void submit(e)}>
      <div className="vitals-grid">
        <div className="temp-row">
          {field('temp', 'vTemp')}
          <fieldset className="choices unit"><legend>{t('vUnit', lang)}</legend>
            {(['F', 'C'] as const).map((u) => (
              <label key={u} className="choice"><input type="radio" name={`${id}-unit`} checked={f.unit === u} onChange={() => setF({ ...f, unit: u })} /> °{u}</label>
            ))}
          </fieldset>
        </div>
        {field('pulse', 'vPulse')}
        {field('sys', 'vBpUpper')}
        {field('dia', 'vBpLower')}
        {field('spo2', 'vSpo2')}
        {field('resp', 'vResp')}
        {field('weight', 'vWeight')}
        {field('height', 'vHeight')}
        {field('glucose', 'vGlucose')}
        {field('pain', 'vPain')}
      </div>
      <label className="choice"><input type="checkbox" checked={f.fasting} onChange={(e) => setF({ ...f, fasting: e.target.checked })} /> {t('vFasting', lang)}</label>
      <div className="field">
        <label htmlFor={`${id}-note`}>{t('vNote', lang)}</label>
        <input id={`${id}-note`} value={f.note} onChange={set('note')} maxLength={500} lang={lang} />
      </div>
      {errors.form && <p role="alert" className="notice">{errors.form}</p>}
      {Object.keys(errors).some((k) => k !== 'form') && <p role="alert" className="notice">{Object.entries(errors).filter(([k]) => k !== 'form').map(([, v]) => v).join(' ')}</p>}
      <div className="actions">
        <button type="submit" className="btn primary" disabled={busy}>{t('saveVitals', lang)}</button>
        <button type="button" className="btn ghost" onClick={onCancel}>{t('cancel', lang)}</button>
      </div>
    </form>
  );
}

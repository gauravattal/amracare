// DEV-059 the discharge screen (handbook 9as, EC-34): the doctor (DISCHARGE_SIGN) chooses how the patient is leaving
// (discharged, against medical advice, left without discharge, died), writes the summary (drafts kept as versions)
// and signs it, which discharges the patient. Each type prints its own documents.
import { useEffect, useId, useState } from 'react';
import { apiBlob } from '../api/client';
import {
  getDischarge, saveDischargeDraft, signDischarge,
  type Admission, type DischargeBody, type DischargeBodyMannerOfDeath, type DischargeSummary,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';
import { dischargeProblem, docKey, fieldKey, FIELDS, instantToIst, istToInstant, missing, NEEDED, SHORT, TYPES, typeKey, whenKey, type DType, type Field } from './discharge';

const MANNERS: DischargeBodyMannerOfDeath[] = ['NATURAL', 'ACCIDENT', 'SUICIDE', 'HOMICIDE', 'PENDING'];

export function DischargeScreen({ lang, admission, onClose }: { lang: Lang; admission: Admission; onClose: () => void }) {
  const [s, setS] = useState<DischargeSummary | null>(null);
  const [type, setType] = useState<DType>('NORMAL');
  const [body, setBody] = useState<DischargeBody>({});
  const [when, setWhen] = useState(instantToIst(new Date().toISOString()));
  const [confirming, setConfirming] = useState(false);
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const id = useId();
  useEffect(() => {
    getDischarge(admission.id).then((r) => {
      const d = r.data as DischargeSummary;
      setS(d);
      if (d.type) setType(d.type);
      if (d.body) setBody(d.body);
      if (d.dischargedAt) setWhen(instantToIst(d.dischargedAt));
    }).catch((x) => setMsg({ ok: false, text: dischargeProblem(x, lang) }));
  }, [admission.id, lang]);

  const set = (f: Field, v: string | boolean | undefined) => setBody({ ...body, [f]: v });
  const save = async () => {
    setConfirming(false);
    try {
      const d = (await saveDischargeDraft(admission.id, { type, body, dischargedAt: istToInstant(when) ?? undefined, version: s?.version ?? 0 })).data as DischargeSummary;
      setS(d); setMsg({ ok: true, text: fill(t('dcSaved', lang), { n: String(d.version ?? 0) }) });
    } catch (x) { setMsg({ ok: false, text: dischargeProblem(x, lang) }); }
  };
  const ask = () => {
    const gaps = missing(type, body);
    const at = istToInstant(when);
    if (gaps.length) { setMsg({ ok: false, text: fill(t('dcErrFill', lang), { fields: gaps.map((f) => t(fieldKey(f), lang)).join(', ') }) }); return; }
    if (!at) { setMsg({ ok: false, text: t('dcErrTime', lang) }); return; }
    setMsg(null); setConfirming(true);
  };
  const sign = async () => {
    try {
      const d = (await signDischarge(admission.id, { type, body, dischargedAt: istToInstant(when)!, version: s?.version ?? 0 })).data as DischargeSummary;
      setS(d); setConfirming(false);
      setMsg({ ok: true, text: t(d.deceased ? 'dcSignedDeath' : 'dcSigned', lang) });
    } catch (x) { setConfirming(false); setMsg({ ok: false, text: dischargeProblem(x, lang) }); }
  };
  const open = async (kind: string, docLang: string) => {
    const tab = window.open('', '_blank');
    try {
      const url = URL.createObjectURL(await apiBlob(`/api/admissions/${admission.id}/discharge/documents/${kind}.pdf?lang=${docLang}`));
      if (tab) tab.location.href = url; else { const a = document.createElement('a'); a.href = url; a.download = `${kind.toLowerCase()}.pdf`; a.click(); }
    } catch (x) { tab?.close(); setMsg({ ok: false, text: dischargeProblem(x, lang) }); }
  };

  const signed = !!s?.signed;
  return (
    <>
      <p><button type="button" className="btn ghost" onClick={onClose}>{t('rbBack', lang)}</button></p>
      <h1>{fill(t('dcTitle', lang), { name: admission.patientName })}</h1>
      <p className="muted">{admission.number} · {admission.currentStay ? `${admission.currentStay.wardName} · ${admission.currentStay.bedCode}` : ''}</p>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      {signed && s ? (
        <section className="panel stack" aria-labelledby={`${id}-docs`}>
          <h2 id={`${id}-docs`}>{fill(t('dcDone', lang), { type: t(typeKey(s.type!), lang) })}</h2>
          <p className="muted">{fill(t('dcSignedBy', lang), { who: s.writtenBy ?? '', n: String(s.version ?? 0) })}</p>
          {s.deceased && <p className="notice">{t('dcDeceasedNote', lang)}</p>}
          <ul className="note-versions" aria-label={t('dcDocs', lang)}>
            {s.documents.map((d) => (
              <li key={d.kind}><span>{t(docKey(d.kind), lang)}</span>
                <span className="actions">{(['en', 'mr', 'hi'] as const).map((l) =>
                  <button key={l} type="button" className="btn ghost" onClick={() => void open(d.kind, l)}>{fill(t('dcOpen', lang), { doc: t(docKey(d.kind), lang), lang: l === 'en' ? 'English' : l === 'mr' ? 'मराठी' : 'हिंदी' })}</button>)}</span></li>
            ))}
          </ul>
        </section>
      ) : s && (
        <form className="panel stack" noValidate aria-label={t('dcFormTitle', lang)} onSubmit={(e) => { e.preventDefault(); ask(); }}>
          <fieldset className="choices">
            <legend>{t('dcHow', lang)}</legend>
            {TYPES.map((x) => <label key={x} className="choice"><input type="radio" name={`${id}-type`} checked={type === x} onChange={() => { setType(x); setConfirming(false); }} /> {t(typeKey(x), lang)}</label>)}
          </fieldset>
          <div className="field"><label htmlFor={`${id}-when`}>{t(whenKey(type), lang)}</label>
            <input id={`${id}-when`} type="datetime-local" value={when} onChange={(e) => setWhen(e.target.value)} /></div>
          {FIELDS[type].map((f) => {
            const need = NEEDED[type].includes(f);
            const label = t(fieldKey(f), lang) + (need ? ` (${t('dcNeeded', lang)})` : '');
            if (f === 'mannerOfDeath') return (
              <div key={f} className="field"><label htmlFor={`${id}-${f}`}>{label}</label>
                <select id={`${id}-${f}`} value={body.mannerOfDeath ?? ''} onChange={(e) => set(f, e.target.value || undefined)}>
                  <option value="">{t('dcChoose', lang)}</option>{MANNERS.map((m) => <option key={m} value={m}>{t(`dcManner_${m}` as Parameters<typeof t>[0], lang)}</option>)}</select></div>
            );
            if (f === 'mlc') return <label key={f} className="choice"><input type="checkbox" checked={!!body.mlc} onChange={(e) => set(f, e.target.checked)} /> {label}</label>;
            return (
              <div key={f} className="field"><label htmlFor={`${id}-${f}`}>{label}</label>
                {SHORT.has(f)
                  ? <input id={`${id}-${f}`} value={(body[f] as string) ?? ''} onChange={(e) => set(f, e.target.value)} maxLength={f.startsWith('cause') ? 1000 : 200} />
                  : <textarea id={`${id}-${f}`} rows={f === 'courseInHospital' ? 5 : 3} value={(body[f] as string) ?? ''} onChange={(e) => set(f, e.target.value)} maxLength={4000} />}
              </div>
            );
          })}
          {type === 'DEATH' && <p className="notice">{t('dcDeathWarn', lang)}</p>}
          {!confirming ? (
            <div className="actions">
              <button type="button" className="btn ghost" onClick={() => void save()}>{t('dcSaveDraft', lang)}</button>
              <button type="submit" className="btn">{t('dcSign', lang)}</button>
            </div>
          ) : (
            <div className="stack" role="group" aria-label={t('dcConfirmTitle', lang)}>
              <p><strong>{fill(t('dcConfirm', lang), { name: admission.patientName, type: t(typeKey(type), lang) })}</strong></p>
              <div className="actions">
                <button type="button" className="btn" onClick={() => void sign()}>{t('dcSignYes', lang)}</button>
                <button type="button" className="btn ghost" onClick={() => setConfirming(false)}>{t('cancel', lang)}</button>
              </div>
            </div>
          )}
        </form>
      )}
    </>
  );
}

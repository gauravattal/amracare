// DEV-031 prescription on a visit (handbook 9n), shown under the visit note. The doctor finds medicines in the
// hospital's list and writes each line (dose in the medicine's unit, how often, days, when, instructions); the server's
// safety checks run as the doctor types and show under each line: allergy (EC-17) and dose above the child range or
// the most a day are hard stops that need a reason to override; low child dose, no recent weight (EC-18) and the same
// ingredient twice or already being taken (EC-20) are warnings. A signed prescription is shown locked; a change is a
// new signed version with a reason, and the pharmacy is told to check again (EC-19).
import { useCallback, useEffect, useId, useRef, useState } from 'react';
import { ApiProblem, apiBlob } from '../api/client';
import {
  checkPrescription, getPrescription, listPrescriptionShares, savePrescription, searchDrugs, sendPrescription,
  type Drug, type Prescription, type RxCheckResult, type RxItem, type RxShare,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { LANG_NAMES, LANGS, t, type Key, type Lang } from '../i18n';
import { whenText } from './notes';
import {
  doseLine, FREQUENCIES, messageStatusText, freqText, isStop, issueText, lineError, linesFrom, newLine, rxProblem, TIMINGS, timingText,
  toInputs, unitText, unresolved, type RxLine,
} from './rx';

const STATE: Record<Prescription['state'], Key> = { DRAFT: 'rsDraft', SIGNED: 'rsSigned', REVISED: 'rsRevised' };

export function RxPanel({ lang, encounterId, canWrite }: { lang: Lang; encounterId: string; canWrite: boolean }) {
  const [rx, setRx] = useState<Prescription | null | undefined>(undefined);
  const [lines, setLines] = useState<RxLine[]>([]);
  const [editing, setEditing] = useState(false);
  const [reason, setReason] = useState('');
  const [check, setCheck] = useState<RxCheckResult | null>(null);
  const [checking, setChecking] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const id = useId();

  const show = useCallback((p: Prescription | null) => {
    setRx(p); setReason(''); setCheck(null);
    setLines(p ? linesFrom(p.current.items) : []);
    setEditing(!!p && canWrite && p.state === 'DRAFT');
  }, [canWrite]);
  const load = useCallback(() => {
    getPrescription(encounterId).then((r) => show(r.data as Prescription))
      .catch((e) => { show(null); if (!(e instanceof ApiProblem && e.status === 404)) setError(rxProblem(e, lang)); });
  }, [encounterId, lang, show]);
  useEffect(load, [load]);

  // the safety checks follow the lines as they are typed (only when every line is complete)
  const seq = useRef(0);
  useEffect(() => {
    if (!editing || lines.length === 0 || lines.some((l) => lineError(l))) { setCheck(null); return; }
    const mine = ++seq.current;
    setChecking(true);
    const h = setTimeout(() => {
      checkPrescription(encounterId, { items: toInputs(lines) })
        .then((r) => { if (mine === seq.current) setCheck(r.data as RxCheckResult); })
        .catch(() => { if (mine === seq.current) setCheck(null); })
        .finally(() => { if (mine === seq.current) setChecking(false); });
    }, 350);
    return () => clearTimeout(h);
  // the override reasons and instructions do not change the checks
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [editing, encounterId, JSON.stringify(lines.map((l) => [l.drugId, l.dose, l.frequency, l.days]))]);

  const signed = !!rx?.signed;
  const save = async (sign: boolean) => {
    if (lines.length === 0) { setError(t('rxEmpty', lang)); return; }
    const bad = lines.map(lineError).find(Boolean);
    if (bad) { setError(t(bad, lang)); return; }
    if (signed && !reason.trim()) { setError(t('errReasonRequired', lang)); return; }
    if (sign && unresolved(lines, check?.lines).length > 0) { setError(t('errOverrideRequired', lang)); return; }
    setBusy(true); setError(null);
    try {
      const r = await savePrescription(encounterId, { items: toInputs(lines), sign, reason: reason.trim() || undefined, baseVersion: rx?.current.version ?? 0 });
      show(r.data as Prescription);
    } catch (e) {
      setError(rxProblem(e, lang));
      if (e instanceof ApiProblem && e.code === 'prescription-changed') load();
    } finally { setBusy(false); }
  };
  const set = (i: number, patch: Partial<RxLine>) => setLines(lines.map((l, j) => (j === i ? { ...l, ...patch } : l)));

  if (rx === undefined) return <p role="status" className="muted">{t('loading', lang)}</p>;
  const left = unresolved(lines, check?.lines).length;
  return (
    <section className="rx" aria-labelledby={`${id}-h`}>
      <h4 id={`${id}-h`} className="plain">{t('rxTitle', lang)}{rx && <span className={`pill${signed ? '' : ' warn'}`}>{t(STATE[rx.state], lang)}</span>}</h4>
      {rx?.signed && (
        <p className="note-times small">{t('nSignedAt', lang)}: <strong>{whenText(rx.signed.writtenAt, lang)}</strong> {fill(t('nBy', lang), { name: rx.signed.writtenByName })}
          {rx.signed.reason && <span> · {t('nReason', lang)}: {rx.signed.reason}</span>}</p>
      )}
      {error && <p role="alert" className="notice">{error}</p>}
      {!editing ? (
        <>
          {rx ? <RxTable lang={lang} items={(rx.signed ?? rx.current).items} /> : <p className="muted">{t('rxNone', lang)}</p>}
          {rx?.signed && <RxShareBar key={rx.signed.version} lang={lang} encounterId={encounterId} version={rx.signed.version} canSend={canWrite} />}
          {canWrite && (
            <div className="actions">
              <button type="button" className="btn" onClick={() => { setEditing(true); setError(null); if (!rx) setLines([]); }}>
                {t(rx ? 'rxChange' : 'rxWrite', lang)}
              </button>
            </div>
          )}
        </>
      ) : (
        <div className="rx-edit">
          {check && (
            <p className="small muted">
              {check.weightKg != null && check.weightAt ? fill(t('rxWeight', lang), { kg: check.weightKg, when: whenText(check.weightAt, lang) }) : t('rxNoWeight', lang)}
              {' · '}{check.allergies.length ? `${t('allergiesLabel', lang)}: ${check.allergies.join(', ')}` : t('noAllergies', lang)}
            </p>
          )}
          <ol className="rx-lines">
            {lines.map((l, i) => {
              const c = check?.lines[i];
              const stop = c?.issues.some(isStop);
              const err = l.dose.trim() ? lineError(l) : null;
              return (
                <li key={l.key} className={stop ? 'rx-line stop' : 'rx-line'}>
                  <div className="row-between"><strong>{l.label}</strong>
                    <button type="button" className="btn ghost" aria-label={`${t('rxRemove', lang)}: ${l.label}`} onClick={() => setLines(lines.filter((_, j) => j !== i))}>{t('rxRemove', lang)}</button>
                  </div>
                  <div className="rx-grid">
                    <div className="field"><label htmlFor={`${id}-${l.key}-dose`}>{fill(t('rxDose', lang), { unit: unitText(l.unit, lang) })}</label>
                      <input id={`${id}-${l.key}-dose`} inputMode="decimal" value={l.dose} onChange={(e) => set(i, { dose: e.target.value })} aria-invalid={!!err} /></div>
                    <div className="field"><label htmlFor={`${id}-${l.key}-freq`}>{t('rxHowOften', lang)}</label>
                      <select id={`${id}-${l.key}-freq`} value={l.frequency} onChange={(e) => set(i, { frequency: e.target.value as RxLine['frequency'] })}>
                        {FREQUENCIES.map((f) => <option key={f} value={f}>{freqText(f, lang)}</option>)}
                      </select></div>
                    <div className="field"><label htmlFor={`${id}-${l.key}-days`}>{t('rxDaysLabel', lang)}</label>
                      <input id={`${id}-${l.key}-days`} inputMode="numeric" value={l.days} onChange={(e) => set(i, { days: e.target.value })} /></div>
                    <div className="field"><label htmlFor={`${id}-${l.key}-when`}>{t('rxWhen', lang)}</label>
                      <select id={`${id}-${l.key}-when`} value={l.timing} onChange={(e) => set(i, { timing: e.target.value as RxLine['timing'] })}>
                        {TIMINGS.map((x) => <option key={x} value={x}>{timingText(x, lang)}</option>)}
                      </select></div>
                  </div>
                  <div className="field"><label htmlFor={`${id}-${l.key}-ins`}>{t('rxInstructions', lang)}</label>
                    <input id={`${id}-${l.key}-ins`} value={l.instructions} maxLength={300} lang={lang} onChange={(e) => set(i, { instructions: e.target.value })} /></div>
                  {err && <p className="field-error">{t(err, lang)}</p>}
                  {c && c.issues.length > 0 && (
                    <ul className="rx-issues">
                      {c.issues.map((x, k) => <li key={k} className={isStop(x) ? 'flag critical' : 'flag warn'}>{issueText(x, lang)}</li>)}
                    </ul>
                  )}
                  {stop && (
                    <div className="field"><label htmlFor={`${id}-${l.key}-ovr`}>{t('rxOverride', lang)}</label>
                      <input id={`${id}-${l.key}-ovr`} value={l.override} maxLength={300} lang={lang} onChange={(e) => set(i, { override: e.target.value })} /></div>
                  )}
                </li>
              );
            })}
          </ol>
          <DrugPicker lang={lang} onPick={(d) => setLines([...lines, newLine(d)])} />
          <p role="status" className="small muted">
            {checking ? t('rxChecking', lang) : left > 0 ? fill(t('rxStopsLeft', lang), { n: left })
              : check && check.lines.every((x) => x.issues.length === 0) ? t('rxChecksOk', lang) : ''}
          </p>
          {signed && (
            <div className="field"><label htmlFor={`${id}-reason`}>{t('rxReasonChange', lang)}</label>
              <input id={`${id}-reason`} value={reason} maxLength={500} lang={lang} onChange={(e) => setReason(e.target.value)} /></div>
          )}
          <p className="muted small">{t('rxSignNote', lang)}</p>
          <div className="actions">
            <button type="button" className="btn primary" disabled={busy} onClick={() => void save(true)}>{t(signed ? 'rxSignRevision' : 'rxSign', lang)}</button>
            {!signed && <button type="button" className="btn" disabled={busy} onClick={() => void save(false)}>{t('nSaveDraft', lang)}</button>}
            {(signed || !rx) && <button type="button" className="btn ghost" onClick={() => { show(rx ?? null); setError(null); }}>{t('cancel', lang)}</button>}
          </div>
        </div>
      )}
      {rx && rx.versions.length > 1 && (
        <details className="more">
          <summary>{t('nVersions', lang)} ({rx.versions.length})</summary>
          <ol className="note-versions">
            {rx.versions.map((v) => (
              <li key={v.version}>
                <strong>{fill(t('nVersion', lang), { n: v.version })}</strong> <span className="pill">{t(v.status === 'SIGNED' ? 'rsSigned' : 'rsDraft', lang)}</span>
                <span className="muted small"> {whenText(v.writtenAt, lang)} · {v.writtenByName}</span>
                {v.reason && <span className="small"> · {t('nReason', lang)}: {v.reason}</span>}
                <span className="small"> · {v.items.map((x) => x.drugName).join(', ')}</span>
              </li>
            ))}
          </ol>
        </details>
      )}
    </section>
  );
}

function RxTable({ lang, items }: { lang: Lang; items: readonly RxItem[] }) {
  return (
    <table className="rx-table">
      <thead><tr><th scope="col">{t('rxMedicine', lang)}</th><th scope="col">{t('rxHowOften', lang)}</th></tr></thead>
      <tbody>
        {items.map((i) => (
          <tr key={i.line}>
            <td><strong>{i.drugName}</strong>{i.instructions && <><br /><span className="small">{i.instructions}</span></>}
              {i.issues.length > 0 && (
                <ul className="rx-issues">
                  {i.issues.map((x, k) => <li key={k} className={isStop(x) ? 'flag critical' : 'flag warn'}>{issueText(x, lang)}</li>)}
                </ul>
              )}
              {i.overrideReason && <p className="small"><strong>{fill(t('rxOverridden', lang), { reason: i.overrideReason })}</strong></p>}
            </td>
            <td>{doseLine(i, lang)}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

function DrugPicker({ lang, onPick }: { lang: Lang; onPick: (d: Drug) => void }) {
  const [q, setQ] = useState('');
  const [found, setFound] = useState<Drug[] | null>(null);
  const id = useId();
  useEffect(() => {
    if (q.trim().length < 2) { setFound(null); return; }
    const h = setTimeout(() => {
      searchDrugs({ q: q.trim(), limit: 8 }).then((r) => setFound(r.data as Drug[])).catch(() => setFound([]));
    }, 250);
    return () => clearTimeout(h);
  }, [q]);
  return (
    <div className="rx-picker">
      <div className="field">
        <label htmlFor={`${id}-q`}>{t('rxAddMedicine', lang)}</label>
        <input id={`${id}-q`} type="search" value={q} onChange={(e) => setQ(e.target.value)} aria-describedby={`${id}-hint`} autoComplete="off" />
        <p id={`${id}-hint`} className="muted small">{t('rxSearchHint', lang)}</p>
      </div>
      {found && (found.length === 0 ? <p className="muted small">{t('rxNoMatch', lang)}</p> : (
        <ul className="rx-found" aria-label={t('rxAddMedicine', lang)}>
          {found.map((d) => (
            <li key={d.id}><button type="button" className="btn ghost" onClick={() => { onPick(d); setQ(''); setFound(null); }}>{d.label}</button></li>
          ))}
        </ul>
      ))}
    </div>
  );
}

/** DEV-032: print the signed prescription as a PDF in any language; what was sent to the patient; send again. */
function RxShareBar({ lang, encounterId, version, canSend }: { lang: Lang; encounterId: string; version: number; canSend: boolean }) {
  const [pdfLang, setPdfLang] = useState<Lang | ''>('');
  const [shares, setShares] = useState<RxShare[] | null>(null);
  const [busy, setBusy] = useState(false);
  const [note, setNote] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const id = useId();
  const load = useCallback(() => listPrescriptionShares(encounterId).then((r) => { const x = r.data as RxShare[]; setShares(x); return x; })
    .catch(() => { setShares((old) => old ?? []); return [] as RxShare[]; }), [encounterId]);
  useEffect(() => {
    // the automatic send happens after signing, once the PDF is made: look every 3 s for up to 30 s until it is listed
    let tries = 0;
    let h: ReturnType<typeof setTimeout> | undefined;
    const look = () => void load().then((x) => {
      if (!x.some((s) => s.sentBy === 'system' && s.version === version) && ++tries < 10) h = setTimeout(look, 3000);
    });
    look();
    return () => clearTimeout(h);
  }, [load, version]);

  const openPdf = async () => {
    setError(null); setNote(t('rxPdfOpening', lang));
    const tab = window.open('', '_blank');   // opened now, while the click still counts, so browsers do not block it
    try {
      const q = pdfLang ? `?lang=${pdfLang}` : '';
      const blob = await apiBlob(`/api/encounters/${encounterId}/prescription/pdf${q}`);
      const url = URL.createObjectURL(blob);
      if (tab) tab.location.href = url;
      else { const a = document.createElement('a'); a.href = url; a.download = 'prescription.pdf'; a.click(); }
      setNote(null);
    } catch (e) { tab?.close(); setNote(null); setError(rxProblem(e, lang)); }
  };
  const sendAgain = async () => {
    setBusy(true); setError(null); setNote(null);
    try { await sendPrescription(encounterId); setNote(t('rxSentNow', lang)); void load(); }
    catch (e) { setError(rxProblem(e, lang)); } finally { setBusy(false); }
  };
  return (
    <div className="rx-share stack">
      <div className="actions">
        <div className="field inline">
          <label htmlFor={`${id}-lang`}>{t('rxPdfLang', lang)}</label>
          <select id={`${id}-lang`} value={pdfLang} onChange={(e) => setPdfLang(e.target.value as Lang | '')}>
            <option value="">{t('rxPdfPatientLang', lang)}</option>
            {LANGS.map((l) => <option key={l} value={l}>{LANG_NAMES[l]}</option>)}
          </select>
        </div>
        <button type="button" className="btn" onClick={() => void openPdf()}>{t('rxPdf', lang)}</button>
        {canSend && <button type="button" className="btn" disabled={busy} onClick={() => void sendAgain()}>{t('rxSendAgain', lang)}</button>}
      </div>
      {note && <p role="status" className="small muted">{note}</p>}
      {error && <p role="alert" className="notice">{error}</p>}
      {shares && (
        <div className="small">
          <strong>{t('rxShares', lang)}</strong>
          {shares.length === 0 ? <p className="muted">{t('rxSharesNone', lang)}</p> : (
            <ul className="rx-shares">
              {shares.map((x, i) => (
                <li key={i}>
                  {fill(t('rxShareLine', lang), { when: whenText(x.sentAt, lang), v: x.version, lang: LANG_NAMES[x.language as Lang] ?? x.language,
                    status: messageStatusText(x.messageStatus, lang) })}
                  {x.sentBy === 'system' ? ` · ${t('rxShareAuto', lang)}` : ''}
                  <span className="muted"> · {fill(t('rxLinkValid', lang), { until: whenText(x.expiresAt, lang) })}</span>
                </li>
              ))}
            </ul>
          )}
        </div>
      )}
    </div>
  );
}


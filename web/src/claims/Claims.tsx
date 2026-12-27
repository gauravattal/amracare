// DEV-073 the claim tracker (handbook 9ax): final bills with a payer's share become claims; the clerk records what the
// payer does — the submission, queries with deadlines (EC-47), enhancements, settlements with deduction lines (EC-48),
// rejections with a reason (EC-49), appeals — and what happens to the rest: moved to the patient's account, or written
// off with another person's approval. CLAIM_MANAGE; CLAIM_WRITE_OFF decides a write-off.
import { useCallback, useEffect, useId, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { apiBlob } from '../api/client';
import {
  answerClaimQuery, appealClaim, claimReceivables, type Receivables as ReceivablesReport, askClaimWriteOff, claimRejectionReport, decideClaimWriteOff, enhanceClaim, getClaim, getClaimsSetting,
  listClaimQueriesDue, listClaims, listClaimsToFile, makeClaim, moveClaimToPatient, recordClaimQuery, rejectClaim, saveClaimsSetting, settleClaim,
  submitClaim, uploadClaimDocument, type Claim, type ClaimQueryDue, type ClaimRejectionRow, type ClaimsSetting, type ClaimStatus, type ClaimSummary,
  type ClaimToFile, type ClaimRejectReason, type ClaimDeductionLineReason,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { inr } from '../billing/billing';
import { newUploadId, sizeText } from '../clinical/lab';
import { t, type Key, type Lang } from '../i18n';
import { todayIst } from '../schedules/schedules';
import {
  actionsFor, AGE_COLUMNS, BUCKET_KEY, claimProblem, receivablesCsv, DEDUCTION_REASONS, deductionKey, deductionTotal, dueText, openQuery, REJECT_REASONS, reasonKey, rupees, STATUS_KEY,
  waitingWriteOff, type Action,
} from './claims';

type Msg = { ok: boolean; text: string } | null;
const STATUSES: ClaimStatus[] = ['TO_SUBMIT', 'SUBMITTED', 'QUERY', 'PARTLY_SETTLED', 'REJECTED', 'CLOSED'];

export function Claims({ lang, permissions }: { lang: Lang; permissions: readonly string[] }) {
  const [toFile, setToFile] = useState<ClaimToFile[]>([]);
  const [due, setDue] = useState<ClaimQueryDue[]>([]);
  const [list, setList] = useState<ClaimSummary[]>([]);
  const [status, setStatus] = useState<'' | ClaimStatus>('');
  const [open, setOpen] = useState<Claim | null>(null);
  const [msg, setMsg] = useState<Msg>(null);
  const id = useId();
  const load = useCallback(async () => {
    try {
      const [a, b, c] = await Promise.all([listClaimsToFile(), listClaimQueriesDue(), listClaims(status ? { status } : undefined)]);
      setToFile(a.data as ClaimToFile[]); setDue(b.data as ClaimQueryDue[]); setList(c.data as ClaimSummary[]);
    } catch (x) { setMsg({ ok: false, text: claimProblem(x, lang) }); }
  }, [status, lang]);
  useEffect(() => { void load(); }, [load]);
  const show = async (claimId: string) => {
    try { setOpen((await getClaim(claimId)).data as Claim); setMsg(null); }
    catch (x) { setMsg({ ok: false, text: claimProblem(x, lang) }); }
  };
  const make = async (bill: ClaimToFile) => {
    try { setOpen((await makeClaim({ billId: bill.billId })).data as Claim); setMsg({ ok: true, text: t('clMade', lang) }); void load(); }
    catch (x) { setMsg({ ok: false, text: claimProblem(x, lang) }); }
  };
  const changed = (c: Claim, text: string) => { setOpen(c); setMsg({ ok: true, text }); void load(); };

  return (
    <div className="stack">
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      {open
        ? <ClaimDetail key={open.id} lang={lang} claim={open} canWriteOff={permissions.includes('CLAIM_WRITE_OFF')} onChange={changed}
            onError={(text) => setMsg({ ok: false, text })} onClose={() => { setOpen(null); setMsg(null); }} />
        : <>
          <section className="panel stack" aria-labelledby={`${id}-due`}>
            <h2 id={`${id}-due`}>{t('clQueriesDue', lang)}</h2>
            {due.length === 0 ? <p className="muted">{t('clNoQueries', lang)}</p> : (
              <ul className="note-versions" aria-label={t('clQueriesDue', lang)}>
                {due.map((q) => (
                  <li key={q.queryId} className={q.daysLeft <= 1 ? 'warn' : undefined}>
                    <span><strong>{dueText(q.daysLeft, lang)}</strong> · {q.dueOn} · {q.payerName} · {q.claimNumber ?? ''} · {q.patientName} — {q.question}</span>
                    <button type="button" className="btn ghost" onClick={() => void show(q.claimId)}>{fill(t('clOpenClaim', lang), { name: q.patientName })}</button>
                  </li>))}
              </ul>)}
          </section>
          <section className="panel stack" aria-labelledby={`${id}-file`}>
            <h2 id={`${id}-file`}>{t('clToFile', lang)}</h2>
            {toFile.length === 0 ? <p className="muted">{t('clNothingToFile', lang)}</p> : (
              <ul className="note-versions" aria-label={t('clToFile', lang)}>
                {toFile.map((b) => (
                  <li key={b.billId}>
                    <span>{b.billNumber} · {b.patientName} · {b.payerName} · {inr(b.payerShare)}</span>
                    <button type="button" className="btn" onClick={() => void make(b)}>{fill(t('clMake', lang), { name: b.patientName })}</button>
                  </li>))}
              </ul>)}
          </section>
          <section className="panel stack" aria-labelledby={`${id}-list`}>
            <h2 id={`${id}-list`}>{t('clList', lang)}</h2>
            <div className="field"><label htmlFor={`${id}-st`}>{t('clShow', lang)}</label>
              <select id={`${id}-st`} value={status} onChange={(e) => setStatus(e.target.value as '' | ClaimStatus)}>
                <option value="">{t('clAll', lang)}</option>
                {STATUSES.map((s) => <option key={s} value={s}>{t(STATUS_KEY[s], lang)}</option>)}
              </select></div>
            {list.length === 0 ? <p className="muted">{t('clNone', lang)}</p> : (
              <div className="table-wrap" tabIndex={0}><table className="table">
                <thead><tr><th>{t('clPatient', lang)}</th><th>{t('clPayer', lang)}</th><th>{t('clNumber', lang)}</th><th>{t('clState', lang)}</th>
                  <th>{t('clClaimed', lang)}</th><th>{t('clSettled', lang)}</th><th>{t('clOutstanding', lang)}</th><th><span className="sr-only">{t('clOpen', lang)}</span></th></tr></thead>
                <tbody>{list.map((c) => (
                  <tr key={c.id}><td>{c.patientName}</td><td>{c.payerName}</td><td>{c.claimNumber ?? '—'}</td>
                    <td><span className="pill">{t(STATUS_KEY[c.status], lang)}</span>{c.queryDueOn ? ` · ${fill(t('clQueryBy', lang), { date: c.queryDueOn })}` : ''}</td>
                    <td>{inr(c.claimed)}</td><td>{inr(c.settled)}</td><td>{inr(c.outstanding)}</td>
                    <td><button type="button" className="btn ghost" onClick={() => void show(c.id)}>{fill(t('clOpenClaim', lang), { name: c.patientName })}</button></td></tr>))}
                </tbody>
              </table></div>)}
          </section>
          <ReceivablesSection lang={lang} onOpen={(claimId) => void show(claimId)} />
          <RejectionReport lang={lang} />
          <ReminderSetting lang={lang} />
        </>}
    </div>
  );
}

function ClaimDetail({ lang, claim: c, canWriteOff, onChange, onError, onClose }: {
  lang: Lang; claim: Claim; canWriteOff: boolean; onChange: (c: Claim, text: string) => void; onError: (text: string) => void; onClose: () => void;
}) {
  const actions = actionsFor(c, canWriteOff);
  const [chosen, setAction] = useState<Action | null>(null);
  const action = chosen && actions.includes(chosen) ? chosen : actions[0] ?? null;   // after a step, the next state's first form
  const id = useId();
  const figures: [Key, string][] = [['clClaimed', c.claimed], ['clSettled', c.settled], ['clTds', c.tds], ['clDeducted', c.deducted],
    ['clToPatientDone', c.movedToPatient], ['clWrittenOff', c.writtenOff], ['clOutstanding', c.outstanding]];
  const run = async (f: () => Promise<{ data: unknown }>, done: Key) => {
    try { onChange((await f()).data as Claim, t(done, lang)); return true; }
    catch (x) { onError(claimProblem(x, lang)); return false; }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <div className="actions"><button type="button" className="btn ghost" onClick={onClose}>{t('clBack', lang)}</button></div>
      <h2 id={`${id}-h`}>{c.patientName} · {c.payerName} · <span className="pill">{t(STATUS_KEY[c.status], lang)}</span></h2>
      <p className="muted">{c.billNumber} · {c.admissionNumber}{c.claimNumber ? ` · ${t('clNumber', lang)} ${c.claimNumber}` : ''}</p>
      <dl className="figures" aria-label={t('clFigures', lang)}>
        {figures.map(([k, v]) => <div key={k}><dt>{t(k, lang)}</dt><dd>{inr(v)}</dd></div>)}
      </dl>
      {c.writeOffWaiting && <p className="notice" role="note">{t(canWriteOff ? 'clWaitingDecide' : 'clWaitingOther', lang)}</p>}
      {actions.length > 0 && (
        <div className="actions" role="group" aria-label={t('clRecord', lang)}>
          {actions.map((a) => <button key={a} type="button" className={a === action ? 'btn' : 'btn ghost'} aria-pressed={a === action}
            onClick={() => setAction(a)}>{t(`clA_${a}` as Key, lang)}</button>)}
        </div>)}
      {action && <ActionForm key={action} lang={lang} claim={c} action={action} run={run} onError={onError} />}
      <h3>{t('clHistory', lang)}</h3>
      <ol className="note-versions" aria-label={t('clHistory', lang)}>
        {c.events.map((e) => (
          <li key={e.id}><span><strong>{t(`clE_${e.kind}` as Key, lang)}</strong> · {e.occurredOn}
            {e.amount ? ` · ${inr(e.amount)}` : ''}{e.claimNumber ? ` · ${e.claimNumber}` : ''}{e.dueOn ? ` · ${fill(t('clQueryBy', lang), { date: e.dueOn })}` : ''}
            {e.reason ? ` · ${t(reasonKey(e.reason), lang)}` : ''}{e.reference ? ` · ${e.reference}` : ''}{e.text ? ` — ${e.text}` : ''}
            {e.deductions.length > 0 ? ` (${e.deductions.map((d) => `${t(deductionKey(d.reason), lang)} ${inr(d.amount)}${d.note ? ` ${d.note}` : ''}`).join('; ')})` : ''}
            {' · '}{e.recordedBy}</span></li>))}
      </ol>
      <Papers lang={lang} claim={c} onChange={onChange} onError={onError} />
    </section>
  );
}

function Field({ id, label, children }: { id: string; label: string; children: ReactNode }) {
  return <div className="field"><label htmlFor={id}>{label}</label>{children}</div>;
}

function ActionForm({ lang, claim: c, action, run, onError }: {
  lang: Lang; claim: Claim; action: Action; run: (f: () => Promise<{ data: unknown }>, done: Key) => Promise<boolean>; onError: (text: string) => void;
}) {
  const today = todayIst();
  const [f, setF] = useState({ number: '', date: today, due: '', text: '', amount: '', ref: '', reason: 'NOT_COVERED' as string });
  const [lines, setLines] = useState<{ reason: string; amount: string; note: string }[]>([]);
  const id = useId();
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value });
  const bad = (k: Key) => { onError(t(k, lang)); };
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const note = f.text.trim();
    switch (action) {
      case 'submit':
        if (!f.number.trim()) return bad('clErrNumber');
        return void run(() => submitClaim(c.id, { claimNumber: f.number.trim(), submittedOn: f.date, note: note || undefined }), 'clDoneSubmit');
      case 'query':
        if (note.length < 2) return bad('clErrQuestion');
        if (!f.due) return bad('clErrDue');
        return void run(() => recordClaimQuery(c.id, { question: note, receivedOn: f.date, dueOn: f.due }), 'clDoneQuery');
      case 'answer': {
        const q = openQuery(c);
        if (!q) return bad('clErrStep');
        if (note.length < 2) return bad('clErrAnswer');
        return void run(() => answerClaimQuery(c.id, q, { answer: note, sentOn: f.date }), 'clDoneAnswer');
      }
      case 'enhance': {
        const a = rupees(f.amount);
        if (!a) return bad('clErrAmount');
        return void run(() => enhanceClaim(c.id, { newTotal: a, sentOn: f.date, note: note || undefined }), 'clDoneEnhance');
      }
      case 'settle': {
        const paid = rupees(f.amount, true);
        const total = deductionTotal(lines);
        if (paid === null || total === null) return bad('clErrAmount');
        if (Number(paid) === 0 && total === 0) return bad('clErrSettleNothing');
        return void run(() => settleClaim(c.id, { paid, paidOn: f.date, utr: f.ref.trim() || undefined, note: note || undefined,
          deductions: lines.map((l) => ({ reason: l.reason as ClaimDeductionLineReason, amount: rupees(l.amount)!, note: l.note.trim() || undefined })) }), 'clDoneSettle');
      }
      case 'reject':
        if (note.length < 2) return bad('clErrReasonText');
        return void run(() => rejectClaim(c.id, { reason: f.reason as ClaimRejectReason, text: note, rejectedOn: f.date, reference: f.ref.trim() || undefined }), 'clDoneReject');
      case 'appeal':
        if (note.length < 2) return bad('clErrNote');
        return void run(() => appealClaim(c.id, { note, sentOn: f.date }), 'clDoneAppeal');
      case 'toPatient':
      case 'writeOff': {
        const a = rupees(f.amount);
        if (!a) return bad('clErrAmount');
        if (note.length < 2) return bad('clErrNote');
        return void run(() => (action === 'toPatient' ? moveClaimToPatient : askClaimWriteOff)(c.id, { amount: a, note }),
          action === 'toPatient' ? 'clDoneToPatient' : 'clDoneAsked');
      }
      default:
    }
  };
  const decide = (approve: boolean) => {
    const ask = waitingWriteOff(c);
    if (!ask) return bad('clErrStep');
    if (!approve && f.text.trim().length < 2) return bad('clErrNote');
    void run(() => decideClaimWriteOff(c.id, ask, { approve, note: f.text.trim() || undefined }), approve ? 'clDoneApproved' : 'clDoneRefused');
  };
  const dateLabel: Record<Action, Key> = { submit: 'clSentOn', query: 'clReceivedOn', answer: 'clSentOn', enhance: 'clSentOn', settle: 'clPaidOn',
    reject: 'clRejectedOn', appeal: 'clSentOn', toPatient: 'clSentOn', writeOff: 'clSentOn', decide: 'clSentOn' };
  const textLabel: Record<Action, Key> = { submit: 'clNote', query: 'clQuestion', answer: 'clAnswer', enhance: 'clNote', settle: 'clNote',
    reject: 'clReasonText', appeal: 'clAppealNote', toPatient: 'clWhy', writeOff: 'clWhy', decide: 'clDecideNote' };
  const amountLabel: Partial<Record<Action, Key>> = { enhance: 'clNewTotal', settle: 'clPaid', toPatient: 'clAmount', writeOff: 'clAmount' };
  const hasDate = action !== 'toPatient' && action !== 'writeOff' && action !== 'decide';
  return (
    <form className="stack lab-form" noValidate onSubmit={(e) => void submit(e)} aria-label={t(`clA_${action}` as Key, lang)}>
      {action === 'toPatient' && <p className="muted">{t('clToPatientLead', lang)}</p>}
      {action === 'writeOff' && <p className="muted">{t('clWriteOffLead', lang)}</p>}
      {action === 'enhance' && <p className="muted">{t('clEnhanceLead', lang)}</p>}
      <div className="rx-grid">
        {action === 'submit' && <Field id={`${id}-n`} label={t('clNumber', lang)}><input id={`${id}-n`} maxLength={60} value={f.number} onChange={set('number')} /></Field>}
        {action === 'reject' && <Field id={`${id}-r`} label={t('clReason', lang)}>
          <select id={`${id}-r`} value={f.reason} onChange={set('reason')}>{REJECT_REASONS.map((r) => <option key={r} value={r}>{t(reasonKey(r), lang)}</option>)}</select></Field>}
        {amountLabel[action] && <Field id={`${id}-a`} label={t(amountLabel[action]!, lang)}><input id={`${id}-a`} inputMode="decimal" value={f.amount} onChange={set('amount')} /></Field>}
        {hasDate && <Field id={`${id}-d`} label={t(dateLabel[action], lang)}><input id={`${id}-d`} type="date" max={today} value={f.date} onChange={set('date')} /></Field>}
        {action === 'query' && <Field id={`${id}-due`} label={t('clDueOn', lang)}><input id={`${id}-due`} type="date" min={f.date} value={f.due} onChange={set('due')} /></Field>}
        {(action === 'settle' || action === 'reject') && <Field id={`${id}-ref`} label={t(action === 'settle' ? 'clUtr' : 'clReference', lang)}>
          <input id={`${id}-ref`} maxLength={60} value={f.ref} onChange={set('ref')} /></Field>}
      </div>
      {action === 'settle' && (
        <fieldset className="stack">
          <legend>{t('clDeductions', lang)}</legend>
          {lines.map((l, n) => (
            <div className="rx-grid" key={n}>
              <Field id={`${id}-lr${n}`} label={fill(t('clDeductionReason', lang), { n: String(n + 1) })}>
                <select id={`${id}-lr${n}`} value={l.reason} onChange={(e) => setLines(lines.map((x, i) => (i === n ? { ...x, reason: e.target.value } : x)))}>
                  {DEDUCTION_REASONS.map((r) => <option key={r} value={r}>{t(deductionKey(r), lang)}</option>)}</select></Field>
              <Field id={`${id}-la${n}`} label={fill(t('clDeductionAmount', lang), { n: String(n + 1) })}>
                <input id={`${id}-la${n}`} inputMode="decimal" value={l.amount} onChange={(e) => setLines(lines.map((x, i) => (i === n ? { ...x, amount: e.target.value } : x)))} /></Field>
              <Field id={`${id}-ln${n}`} label={fill(t('clDeductionNote', lang), { n: String(n + 1) })}>
                <input id={`${id}-ln${n}`} maxLength={200} value={l.note} onChange={(e) => setLines(lines.map((x, i) => (i === n ? { ...x, note: e.target.value } : x)))} /></Field>
              <button type="button" className="btn ghost" onClick={() => setLines(lines.filter((_, i) => i !== n))}>{fill(t('clRemoveLine', lang), { n: String(n + 1) })}</button>
            </div>))}
          <div className="actions"><button type="button" className="btn ghost" onClick={() => setLines([...lines, { reason: lines.length ? 'NON_PAYABLE_ITEMS' : 'TDS', amount: '', note: '' }])}>
            {t('clAddLine', lang)}</button></div>
        </fieldset>)}
      <Field id={`${id}-t`} label={t(textLabel[action], lang)}><textarea id={`${id}-t`} rows={2} maxLength={2000} value={f.text} onChange={set('text')} /></Field>
      <div className="actions">
        {action === 'decide'
          ? <><button type="button" className="btn" onClick={() => decide(true)}>{t('clApprove', lang)}</button>
            <button type="button" className="btn ghost" onClick={() => decide(false)}>{t('clRefuse', lang)}</button></>
          : <button type="submit" className="btn">{t('clSave', lang)}</button>}
      </div>
    </form>
  );
}

function Papers({ lang, claim: c, onChange, onError }: { lang: Lang; claim: Claim; onChange: (c: Claim, text: string) => void; onError: (text: string) => void }) {
  const [name, setName] = useState('');
  const [file, setFile] = useState<File | null>(null);
  const uploadId = useRef(newUploadId());   // kept across retries, so a repeated upload is saved once
  const id = useId();
  const send = async (e: FormEvent) => {
    e.preventDefault();
    if (!file) return onError(t('clErrNoFile', lang));
    if (name.trim().length < 2) return onError(t('clErrPaperName', lang));
    if (file.size > 10 * 1024 * 1024) return onError(t('clErrFileSize', lang));
    try {
      onChange((await uploadClaimDocument(c.id, { uploadId: uploadId.current, name: name.trim() }, { file })).data as Claim, t('clPaperSaved', lang));
      uploadId.current = newUploadId(); setName(''); setFile(null);
    } catch (x) { onError(claimProblem(x, lang)); }
  };
  const view = async (docId: string) => {
    const tab = window.open('', '_blank');
    try {
      const url = URL.createObjectURL(await apiBlob(`/api/claims/${c.id}/documents/${docId}`));
      if (tab) tab.location.href = url; else window.location.assign(url);
    } catch (x) { tab?.close(); onError(claimProblem(x, lang)); }
  };
  return (
    <>
      <h3>{t('clPapers', lang)}</h3>
      {c.documents.length === 0 ? <p className="muted">{t('clNoPapers', lang)}</p> : (
        <ul className="note-versions" aria-label={t('clPapers', lang)}>
          {c.documents.map((d) => <li key={d.id}><span>{d.name} · {d.fileName} · {sizeText(d.size)} · {d.uploadedBy}</span>
            <button type="button" className="btn ghost" onClick={() => void view(d.id)}>{fill(t('clOpenPaper', lang), { name: d.name })}</button></li>)}
        </ul>)}
      <form className="stack lab-form" noValidate onSubmit={(e) => void send(e)} aria-label={t('clAddPaper', lang)}>
        <div className="rx-grid">
          <Field id={`${id}-pn`} label={t('clPaperName', lang)}><input id={`${id}-pn`} maxLength={120} value={name} onChange={(e) => setName(e.target.value)} /></Field>
          <Field id={`${id}-pf`} label={t('clPaperFile', lang)}><input id={`${id}-pf`} type="file" accept="application/pdf,image/jpeg,image/png"
            onChange={(e) => { setFile(e.target.files?.[0] ?? null); uploadId.current = newUploadId(); }} /></Field>
        </div>
        <div className="actions"><button type="submit" className="btn">{t('clAddPaper', lang)}</button></div>
      </form>
    </>
  );
}

/** DEV-074: what payers still owe, by payer and age, as of a date (handbook 9ay). */
function ReceivablesSection({ lang, onOpen }: { lang: Lang; onOpen: (claimId: string) => void }) {
  const today = todayIst();
  const [asOf, setAsOf] = useState(today);
  const [r, setR] = useState<ReceivablesReport | null>(null);
  const [err, setErr] = useState('');
  const id = useId();
  const show = async (e?: FormEvent) => {
    e?.preventDefault();
    try { setR((await claimReceivables({ asOf })).data as ReceivablesReport); setErr(''); }
    catch (x) { setR(null); setErr(claimProblem(x, lang)); }
  };
  const download = () => {
    if (!r) return;
    const url = URL.createObjectURL(new Blob(['\uFEFF' + receivablesCsv(r, lang)], { type: 'text/csv;charset=utf-8' }));
    const a = document.createElement('a');
    a.href = url; a.download = `claim-receivables-${r.asOf}.csv`; a.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  };
  const cells = (x: ReceivablesReport['total']) => <>{AGE_COLUMNS.map(([f]) => <td key={f}>{inr(x[f])}</td>)}<td><strong>{inr(x.total)}</strong></td></>;
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('clReceivables', lang)}</h2>
      <p className="muted">{t('clReceivablesLead', lang)}</p>
      <form className="rx-grid" noValidate onSubmit={(e) => void show(e)} aria-label={t('clReceivables', lang)}>
        <Field id={`${id}-d`} label={t('clAsOf', lang)}><input id={`${id}-d`} type="date" max={today} value={asOf} onChange={(e) => setAsOf(e.target.value)} /></Field>
        <div className="actions"><button type="submit" className="btn">{t('clShowReport', lang)}</button>
          {r && <button type="button" className="btn ghost" onClick={download}>{t('clDownloadCsv', lang)}</button>}</div>
      </form>
      {err && <p role="alert" className="notice">{err}</p>}
      {r && (r.payers.length === 0 ? <p className="muted">{t('clNothingOwed', lang)}</p> : <>
        <div className="table-wrap" tabIndex={0} role="region" aria-label={fill(t('clByPayer', lang), { date: r.asOf })}><table className="table" aria-label={fill(t('clByPayer', lang), { date: r.asOf })}>
          <thead><tr><th>{t('clPayer', lang)}</th><th>{t('clCount', lang)}</th>{AGE_COLUMNS.map(([f, k]) => <th key={f}>{t(k, lang)}</th>)}<th>{t('clTotal', lang)}</th></tr></thead>
          <tbody>{r.payers.map((p) => <tr key={p.payerId ?? p.payerName}><td>{p.payerName}</td><td>{p.claims}</td>{cells(p)}</tr>)}</tbody>
          <tfoot><tr><th scope="row">{t('clTotal', lang)}</th><td>{r.total.claims}</td>{cells(r.total)}</tr></tfoot>
        </table></div>
        <div className="table-wrap" tabIndex={0} role="region" aria-label={t('clOwedClaims', lang)}><table className="table" aria-label={t('clOwedClaims', lang)}>
          <thead><tr><th>{t('clPayer', lang)}</th><th>{t('clPatient', lang)}</th><th>{t('clNumber', lang)}</th><th>{t('clSentOn', lang)}</th><th>{t('clAge', lang)}</th>
            <th>{t('clOutstanding', lang)}</th><th><span className="sr-only">{t('clOpen', lang)}</span></th></tr></thead>
          <tbody>{r.claims.map((c) => (
            <tr key={c.claimId}><td>{c.payerName}</td><td>{c.patientName}</td><td>{c.claimNumber ?? c.billNumber}</td><td>{c.sentOn ?? '—'}</td>
              <td>{t(BUCKET_KEY[c.bucket], lang)}{c.ageDays != null ? ` (${fill(t('clDays', lang), { n: String(c.ageDays) })})` : ''}</td><td>{inr(c.outstanding)}</td>
              <td><button type="button" className="btn ghost" onClick={() => onOpen(c.claimId)}>{fill(t('clOpenClaim', lang), { name: c.patientName })}</button></td></tr>))}
          </tbody>
        </table></div>
      </>)}
    </section>
  );
}

function RejectionReport({ lang }: { lang: Lang }) {
  const today = todayIst();
  const [range, setRange] = useState({ from: `${today.slice(0, 8)}01`, to: today });
  const [rows, setRows] = useState<ClaimRejectionRow[] | null>(null);
  const [err, setErr] = useState('');
  const id = useId();
  const show = async (e?: FormEvent) => {
    e?.preventDefault();
    try { setRows((await claimRejectionReport(range)).data as ClaimRejectionRow[]); setErr(''); }
    catch (x) { setErr(claimProblem(x, lang)); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('clRejections', lang)}</h2>
      <form className="rx-grid" noValidate onSubmit={(e) => void show(e)} aria-label={t('clRejections', lang)}>
        <Field id={`${id}-f`} label={t('clFrom', lang)}><input id={`${id}-f`} type="date" value={range.from} onChange={(e) => setRange({ ...range, from: e.target.value })} /></Field>
        <Field id={`${id}-t`} label={t('clTo', lang)}><input id={`${id}-t`} type="date" value={range.to} onChange={(e) => setRange({ ...range, to: e.target.value })} /></Field>
        <div className="actions"><button type="submit" className="btn">{t('clShowReport', lang)}</button></div>
      </form>
      {err && <p role="alert" className="notice">{err}</p>}
      {rows && (rows.length === 0 ? <p className="muted">{t('clNoRejections', lang)}</p> : (
        <div className="table-wrap" tabIndex={0}><table className="table" aria-label={t('clRejections', lang)}>
          <thead><tr><th>{t('clPayer', lang)}</th><th>{t('clReason', lang)}</th><th>{t('clCount', lang)}</th><th>{t('clClaimed', lang)}</th></tr></thead>
          <tbody>{rows.map((r) => <tr key={`${r.payerName}-${r.reason}`}><td>{r.payerName}</td><td>{t(reasonKey(r.reason), lang)}</td><td>{r.count}</td><td>{inr(r.amount)}</td></tr>)}</tbody>
        </table></div>))}
    </section>
  );
}

function ReminderSetting({ lang }: { lang: Lang }) {
  const [s, setS] = useState<ClaimsSetting | null>(null);
  const [f, setF] = useState({ name: '', phone: '', lang: 'en', days: '2' });
  const [msg, setMsg] = useState<Msg>(null);
  const id = useId();
  useEffect(() => {
    getClaimsSetting().then((r) => {
      const v = r.data as ClaimsSetting;
      setS(v); setF({ name: v.reminderName ?? '', phone: v.reminderPhone?.replace(/^\+91/, '') ?? '', lang: v.reminderLang, days: String(v.remindDays) });
    }).catch(() => setS(null));
  }, []);
  if (!s) return null;
  const save = async (e: FormEvent) => {
    e.preventDefault();
    const days = Number(f.days);
    if (!Number.isInteger(days) || days < 1 || days > 15) { setMsg({ ok: false, text: t('clErrDays', lang) }); return; }
    if (f.phone && !/^[6-9]\d{9}$/.test(f.phone.replace(/\s/g, ''))) { setMsg({ ok: false, text: t('clErrPhone', lang) }); return; }
    try {
      const v = (await saveClaimsSetting({ reminderName: f.name.trim() || undefined, reminderPhone: f.phone.replace(/\s/g, '') || undefined,
        reminderLang: f.lang, remindDays: days, version: s.version })).data as ClaimsSetting;
      setS(v); setMsg({ ok: true, text: t('saved', lang) });
    } catch (x) { setMsg({ ok: false, text: claimProblem(x, lang) }); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('clReminder', lang)}</h2>
      <p className="muted">{t('clReminderLead', lang)}</p>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      <form className="stack lab-form" noValidate onSubmit={(e) => void save(e)} aria-label={t('clReminder', lang)}>
        <div className="rx-grid">
          <Field id={`${id}-n`} label={t('clReminderName', lang)}><input id={`${id}-n`} maxLength={80} value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></Field>
          <Field id={`${id}-p`} label={t('clReminderPhone', lang)}><input id={`${id}-p`} inputMode="numeric" maxLength={10} value={f.phone} onChange={(e) => setF({ ...f, phone: e.target.value })} /></Field>
          <Field id={`${id}-l`} label={t('clReminderLang', lang)}><select id={`${id}-l`} value={f.lang} onChange={(e) => setF({ ...f, lang: e.target.value })}>
            <option value="en">English</option><option value="mr">मराठी</option><option value="hi">हिन्दी</option></select></Field>
          <Field id={`${id}-d`} label={t('clRemindDays', lang)}><input id={`${id}-d`} inputMode="numeric" maxLength={2} value={f.days} onChange={(e) => setF({ ...f, days: e.target.value })} /></Field>
        </div>
        <div className="actions"><button type="submit" className="btn">{t('clSave', lang)}</button></div>
      </form>
    </section>
  );
}

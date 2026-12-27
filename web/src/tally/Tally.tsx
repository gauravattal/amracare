// DEV-082 /tally "Tally export" (TALLY_EXPORT: admin, owner, billing; handbook 9bf). A period at the working branch:
// Check the period (vouchers by type with totals, any problem, earlier exports that overlap), Export (refused for an
// overlap unless "Export again" is ticked), and the exports with their two files, masters first, then vouchers.
// Ledger names below, as they are in the hospital's Tally company.
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import { ApiProblem, apiBlob } from '../api/client';
import {
  createTallyExport, getTallySetting, listTallyExports, previewTallyExport, saveTallySetting,
  type TallyExport, type TallyLedgers, type TallyPreview, type TallySetting,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';

const TYPE_KEY: Record<string, Key> = { Sales: 'tlSales', 'Credit Note': 'tlCredit', Receipt: 'tlReceipt', Payment: 'tlPayment', Purchase: 'tlPurchase' };
const LEDGER_KEYS: readonly (keyof TallyLedgers)[] = [
  'patients', 'cash', 'card', 'upi', 'bank', 'tdsReceivable', 'roundOff', 'consultation', 'procedure', 'lab', 'room', 'other', 'pharmacy', 'inpatient',
  'discounts', 'pharmacyReturns', 'purchases', 'outputCgst', 'outputSgst', 'inputCgst', 'inputSgst', 'inputIgst',
];
const LEDGER_LABEL: Record<keyof TallyLedgers, Key> = {
  patients: 'tlLgPatients', cash: 'tlLgCash', card: 'tlLgCard', upi: 'tlLgUpi', bank: 'tlLgBank', tdsReceivable: 'tlLgTds', roundOff: 'tlLgRound',
  consultation: 'tlLgConsult', procedure: 'tlLgProcedure', lab: 'tlLgLab', room: 'tlLgRoom', other: 'tlLgOther', pharmacy: 'tlLgPharmacy',
  inpatient: 'tlLgInpatient', discounts: 'tlLgDiscounts', pharmacyReturns: 'tlLgReturns', purchases: 'tlLgPurchases', outputCgst: 'tlLgOutCgst',
  outputSgst: 'tlLgOutSgst', inputCgst: 'tlLgInCgst', inputSgst: 'tlLgInSgst', inputIgst: 'tlLgInIgst',
};

function problem(x: unknown, lang: Lang): string {
  const byCode: Record<string, Key> = {
    'tally-overlap': 'tlErrOverlap', 'tally-empty': 'tlErrEmpty', 'bad-period': 'tlErrPeriod', 'ledger-twice': 'tlErrTwice', 'setting-changed': 'tlErrChanged',
  };
  if (x instanceof ApiProblem && x.code === 'tally-problems') return x.message;
  if (x instanceof ApiProblem && byCode[x.code]) return t(byCode[x.code], lang);
  if (x instanceof ApiProblem && x.status === 400) return t('tlErrForm', lang);
  if (x instanceof ApiProblem && x.status === 403) return t('errForbidden', lang);
  return t('suFailed', lang);
}
const istToday = () => new Date(Date.now() + 5.5 * 3_600_000).toISOString().slice(0, 10);
function lastMonth(): [string, string] {
  const d = new Date(`${istToday().slice(0, 8)}01T00:00:00Z`);
  const end = new Date(d.getTime() - 86_400_000);
  return [`${end.toISOString().slice(0, 8)}01`, end.toISOString().slice(0, 10)];
}
const when = (iso: string, lang: Lang) =>
  new Date(iso).toLocaleString(lang === 'en' ? 'en-IN' : `${lang}-IN`, { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Kolkata' });

async function download(e: TallyExport, part: 'masters' | 'vouchers'): Promise<void> {
  const blob = await apiBlob(`/api/tally/exports/${e.id}/${part}`);
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url; a.download = `amracare-tally-${part}-${e.from}-to-${e.to}.xml`;
  document.body.appendChild(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}

export function TallyScreen({ lang }: { lang: Lang }) {
  const id = useId();
  const [[from, to], setPeriod] = useState<[string, string]>(lastMonth);
  const [preview, setPreview] = useState<TallyPreview | null>(null);
  const [again, setAgain] = useState(false);
  const [list, setList] = useState<TallyExport[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const reload = useCallback(() => { listTallyExports().then((r) => setList(r.data as TallyExport[])).catch((e) => setError(problem(e, lang))); }, [lang]);
  useEffect(() => { reload(); }, [reload]);

  const check = (e: FormEvent) => {
    e.preventDefault();
    setError(null); setNotice(null); setPreview(null); setAgain(false);
    previewTallyExport({ from, to }).then((r) => setPreview(r.data as TallyPreview)).catch((x) => setError(problem(x, lang)));
  };
  const exportNow = () => {
    setBusy(true); setError(null);
    createTallyExport({ from, to, again })
      .then((r) => { const x = r.data as TallyExport; setNotice(fill(t('tlDone', lang), { n: String(x.vouchers) })); setPreview(null); reload(); })
      .catch((x) => setError(problem(x, lang)))
      .finally(() => setBusy(false));
  };
  const fileError = (x: unknown) => setError(problem(x, lang));
  return (
    <section aria-labelledby="tl-h" className="stack-gap">
      <h2 id="tl-h">{t('tally', lang)}</h2>
      <p className="muted">{t('tlLead', lang)}</p>
      {error && <p role="alert" className="notice">{error}</p>}
      {notice && <p role="status" className="success">{notice}</p>}
      <form onSubmit={check} className="row-gap" aria-label={t('tlPeriod', lang)}>
        <label htmlFor={`${id}-f`}>{t('tlFrom', lang)}</label>
        <input id={`${id}-f`} type="date" value={from} max={to} onChange={(e) => setPeriod([e.target.value, to])} required />
        <label htmlFor={`${id}-t`}>{t('tlTo', lang)}</label>
        <input id={`${id}-t`} type="date" value={to} min={from} max={istToday()} onChange={(e) => setPeriod([from, e.target.value])} required />
        <button type="submit" className="btn">{t('tlCheck', lang)}</button>
      </form>
      {preview && (
        <section aria-labelledby="tl-p" className="panel stack-gap">
          <h3 id="tl-p">{fill(t('tlPreviewOf', lang), { from: preview.from, to: preview.to })}</h3>
          <div className="table-wrap" tabIndex={0}>
            <table>
              <caption className="sr-only">{t('tlVouchers', lang)}</caption>
              <thead><tr><th scope="col">{t('tlType', lang)}</th><th scope="col">{t('tlCount', lang)}</th><th scope="col">{t('tlAmount', lang)}</th></tr></thead>
              <tbody>{preview.counts.map((c) => (
                <tr key={c.type}><td>{t(TYPE_KEY[c.type] ?? 'tlSales', lang)}</td><td>{c.vouchers}</td><td>₹{c.amount}</td></tr>
              ))}</tbody>
            </table>
          </div>
          <p>{fill(t('tlLedgers', lang), { n: String(preview.ledgers) })}</p>
          {preview.problems.length > 0 && (
            <div role="alert" className="notice">
              <p><strong>{t('tlProblems', lang)}</strong></p>
              <ul>{preview.problems.map((p) => <li key={p}>{p}</li>)}</ul>
            </div>
          )}
          {preview.earlier.length > 0 && (
            <div className="notice">
              <p>{t('tlEarlier', lang)}</p>
              <ul>{preview.earlier.map((x) => <li key={x.id}>{fill(t('tlEarlierOne', lang), { from: x.from, to: x.to, name: x.createdName, at: when(x.createdAt, lang) })}</li>)}</ul>
              <label className="check"><input type="checkbox" checked={again} onChange={(e) => setAgain(e.target.checked)} /> {t('tlAgain', lang)}</label>
            </div>
          )}
          <p><button type="button" className="btn primary" onClick={exportNow}
            disabled={busy || preview.problems.length > 0 || (preview.earlier.length > 0 && !again)}>{t('tlExport', lang)}</button></p>
        </section>
      )}
      <section aria-labelledby="tl-x" className="stack-gap">
        <h3 id="tl-x">{t('tlExports', lang)}</h3>
        <p className="muted">{t('tlImportHow', lang)}</p>
        {list.length === 0 && <p className="muted">{t('tlNone', lang)}</p>}
        <ul className="results" aria-label={t('tlExports', lang)}>
          {list.map((x) => (
            <li key={x.id} className="stack">
              <span>{fill(t('tlRow', lang), { from: x.from, to: x.to, n: String(x.vouchers), sales: x.sales, receipts: x.receipts, purchases: x.purchases })}</span>
              <span className="muted">{fill(t('tlBy', lang), { name: x.createdName, at: when(x.createdAt, lang) })}</span>
              <span className="row-gap">
                <button type="button" className="btn" onClick={() => void download(x, 'masters').catch(fileError)}
                  aria-label={fill(t('tlMastersFor', lang), { from: x.from, to: x.to })}>{t('tlMasters', lang)}</button>
                <button type="button" className="btn" onClick={() => void download(x, 'vouchers').catch(fileError)}
                  aria-label={fill(t('tlVouchersFor', lang), { from: x.from, to: x.to })}>{t('tlVouchersFile', lang)}</button>
              </span>
            </li>
          ))}
        </ul>
      </section>
      <LedgerNames lang={lang} />
    </section>
  );
}

function LedgerNames({ lang }: { lang: Lang }) {
  const id = useId();
  const [s, setS] = useState<TallySetting | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [saved, setSaved] = useState(false);
  useEffect(() => { getTallySetting().then((r) => setS(r.data as TallySetting)).catch((e) => setError(problem(e, lang))); }, [lang]);
  if (!s) return error ? <p role="alert" className="notice">{error}</p> : null;
  const submit = (e: FormEvent) => {
    e.preventDefault();
    setError(null); setSaved(false);
    saveTallySetting(s).then((r) => { setS(r.data as TallySetting); setSaved(true); }).catch((x) => setError(problem(x, lang)));
  };
  return (
    <details className="panel">
      <summary>{t('tlNames', lang)}</summary>
      <form onSubmit={submit} className="stack" aria-label={t('tlNames', lang)}>
        <p className="muted">{t('tlNamesLead', lang)}</p>
        {error && <p role="alert" className="notice">{error}</p>}
        {saved && <p role="status" className="success">{t('tlSaved', lang)}</p>}
        <label htmlFor={`${id}-co`}>{t('tlCompany', lang)}</label>
        <input id={`${id}-co`} value={s.company ?? ''} maxLength={120} onChange={(e) => setS({ ...s, company: e.target.value })} />
        {LEDGER_KEYS.map((k) => (
          <span key={k} className="stack">
            <label htmlFor={`${id}-${k}`}>{t(LEDGER_LABEL[k], lang)}</label>
            <input id={`${id}-${k}`} value={s.ledgers[k]} required maxLength={80} onChange={(e) => setS({ ...s, ledgers: { ...s.ledgers, [k]: e.target.value } })} />
          </span>
        ))}
        <p><button type="submit" className="btn primary">{t('tlSaveNames', lang)}</button></p>
      </form>
    </details>
  );
}

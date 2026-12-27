// DEV-080 staff licences (handbook 9be, EC-55). On the Staff screen (STAFF_MANAGE): each nurse's, pharmacist's and
// doctor's licence with what is due in 60 or 15 days, expired (the role is held back) or missing, and a form to record
// a licence or its renewal. LicenceNotice, at the top of every screen, tells a person when their own licence is due
// or has ended and which role is held back.
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import { ApiProblem } from '../api/client';
import {
  listStaffLicences, myLicences, recordStaffLicence,
  type MyLicences, type StaffLicence, type StaffLicenceKind, type StaffLicenceState,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';

const KIND_KEY: Record<StaffLicenceKind, Key> = {
  NURSING_COUNCIL: 'lcKindNursing', PHARMACY_COUNCIL: 'lcKindPharmacy', MEDICAL_COUNCIL: 'lcKindMedical',
};
const STATE_KEY: Record<StaffLicenceState, Key> = {
  VALID: 'lcValid', DUE_60: 'lcDue', DUE_15: 'lcDue', EXPIRED: 'lcExpired', MISSING: 'lcMissing',
};
const COUNCIL: Record<StaffLicenceKind, string> = {
  NURSING_COUNCIL: 'Maharashtra Nursing Council', PHARMACY_COUNCIL: 'Maharashtra State Pharmacy Council', MEDICAL_COUNCIL: 'Maharashtra Medical Council',
};
const day = (iso: string, lang: Lang) =>
  new Date(`${iso}T00:00:00+05:30`).toLocaleDateString(lang === 'en' ? 'en-IN' : `${lang}-IN`, { dateStyle: 'medium', timeZone: 'Asia/Kolkata' });

function stateText(l: StaffLicence, lang: Lang): string {
  const s = t(STATE_KEY[l.state], lang);
  return l.state === 'DUE_60' || l.state === 'DUE_15' ? fill(s, { days: String(l.daysLeft ?? 0) }) : s;
}

export function StaffLicences({ lang }: { lang: Lang }) {
  const [list, setList] = useState<StaffLicence[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [editing, setEditing] = useState<string | null>(null);   // staffId|kind
  const reload = useCallback(() => {
    listStaffLicences().then((r) => setList(r.data as StaffLicence[])).catch(() => setError(t('suFailed', lang)));
  }, [lang]);
  useEffect(() => { reload(); }, [reload]);
  return (
    <section aria-labelledby="lc-h" className="panel stack-gap">
      <h3 id="lc-h">{t('lcTitle', lang)}</h3>
      <p className="muted">{t('lcLead', lang)}</p>
      {error && <p role="alert" className="notice">{error}</p>}
      {list && list.length === 0 && <p className="muted">{t('lcNone', lang)}</p>}
      {list && list.length > 0 && (
        <div className="table-wrap" tabIndex={0}>
          <table>
            <caption className="sr-only">{t('lcTitle', lang)}</caption>
            <thead><tr>
              <th scope="col">{t('lcPerson', lang)}</th><th scope="col">{t('lcKind', lang)}</th><th scope="col">{t('lcNumber', lang)}</th>
              <th scope="col">{t('lcUntil', lang)}</th><th scope="col">{t('lcState', lang)}</th><th scope="col"><span className="sr-only">{t('lcRecord', lang)}</span></th>
            </tr></thead>
            <tbody>
              {list.map((l) => {
                const key = `${l.staffId}|${l.kind}`;
                return (
                  <tr key={key}>
                    <td>{l.staffName}</td>
                    <td>{t(KIND_KEY[l.kind], lang)}</td>
                    <td>{l.number ?? '—'}</td>
                    <td>{l.validUntil ? day(l.validUntil, lang) : '—'}</td>
                    <td className={l.state === 'VALID' ? undefined : 'warn-text'}>{stateText(l, lang)}{l.roleHeld && <> · <strong>{t('lcHeld', lang)}</strong></>}</td>
                    <td>
                      {editing === key
                        ? <LicenceForm lang={lang} l={l} onCancel={() => setEditing(null)} onDone={(next) => { setEditing(null); setList(next); }} />
                        : <button type="button" className="btn" onClick={() => setEditing(key)}
                            aria-label={fill(t('lcActionFor', lang), { action: t(l.id ? 'lcRenew' : 'lcRecord', lang), name: l.staffName })}>{t(l.id ? 'lcRenew' : 'lcRecord', lang)}</button>}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}

function LicenceForm({ lang, l, onCancel, onDone }: { lang: Lang; l: StaffLicence; onCancel: () => void; onDone: (list: StaffLicence[]) => void }) {
  const id = useId();
  const [number, setNumber] = useState(l.number ?? '');
  const [council, setCouncil] = useState(l.council ?? COUNCIL[l.kind]);
  const [until, setUntil] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const submit = (e: FormEvent) => {
    e.preventDefault();
    setBusy(true); setError(null);
    recordStaffLicence(l.staffId, { kind: l.kind, number: number.trim(), council: council.trim(), validUntil: until })
      .then((r) => onDone(r.data as StaffLicence[]))
      .catch((x) => setError(x instanceof ApiProblem && x.code === 'bad-validity' ? t('lcErrTen', lang) : x instanceof ApiProblem && x.status === 400 ? t('suErrForm', lang) : t('suFailed', lang)))
      .finally(() => setBusy(false));
  };
  return (
    <form onSubmit={submit} className="stack" aria-label={fill(t('lcRecordFor', lang), { name: l.staffName })}>
      {error && <p role="alert" className="notice">{error}</p>}
      <label htmlFor={`${id}-n`}>{t('lcNumber', lang)}</label>
      <input id={`${id}-n`} value={number} onChange={(e) => setNumber(e.target.value)} required minLength={2} maxLength={40} />
      <label htmlFor={`${id}-c`}>{t('lcCouncil', lang)}</label>
      <input id={`${id}-c`} value={council} onChange={(e) => setCouncil(e.target.value)} required minLength={2} maxLength={120} />
      <label htmlFor={`${id}-u`}>{t('lcUntil', lang)}</label>
      <input id={`${id}-u`} type="date" value={until} onChange={(e) => setUntil(e.target.value)} required />
      <p className="row-gap">
        <button type="submit" className="btn primary" disabled={busy}>{t('lcSave', lang)}</button>
        <button type="button" className="btn" onClick={onCancel}>{t('cancel', lang)}</button>
      </p>
    </form>
  );
}

/** At the top of every screen for hospital staff: their own licence due or ended, and any role held back. */
export function LicenceNotice({ lang }: { lang: Lang }) {
  const [mine, setMine] = useState<MyLicences | null>(null);
  useEffect(() => { myLicences().then((r) => setMine(r.data as MyLicences)).catch(() => setMine(null)); }, []);
  if (!mine) return null;
  const due = mine.licences.filter((l) => l.state === 'DUE_15' || l.state === 'DUE_60' || l.state === 'EXPIRED');
  if (due.length === 0 && mine.heldRoles.length === 0) return null;
  return (
    <div role="status" className="notice">
      {due.map((l) => (
        <p key={l.kind}>{fill(t(l.state === 'EXPIRED' ? 'lcMineExpired' : 'lcMineDue', lang), { licence: t(KIND_KEY[l.kind], lang), date: l.validUntil ? day(l.validUntil, lang) : '' })}</p>
      ))}
      {mine.heldRoles.length > 0 && <p><strong>{t('lcMineHeld', lang)}</strong></p>}
    </div>
  );
}

// DEV-022 Reception desk: find a patient (mobile, number, or name in either script), register a new one with a live
// duplicate warning (EC-02), unknown emergency patients (EC-04), newborns (EC-06), edit/identify, and merge for admins.
// Every rule is checked again on the server; patients.ts holds the form rules.
import { CoveragePanel } from '../claims/Coverage';
import { useEffect, useId, useRef, useState, type FormEvent, type ReactNode } from 'react';
import {
  addPatientLink, endPatientLink, findPossibleDuplicates, getPatient, listPatientLinks, mergePatient, recordGuardianConsent,
  registerPatient, searchPatients, unmergePatient, updatePatient,
  type NewLink, type PatientDetail, type PatientLink, type PatientSummary,
} from '../api/generated/amracare';
import { PrivacyPanel } from '../privacy/PrivacyPanel';
import { LANG_NAMES, LANGS, t, type Key, type Lang } from '../i18n';
import {
  ADULT_AGE, ageText, CONSENTS, duplicateCheckReady, emptyForm, formError, formFrom, formNeedsGuardian, KINS, localMobile,
  problemText, reasonText, RELATIONS, SEXES, sexText, toNewPatient, toUpdate, validMobile, type Consent, type Kin, type Mode,
  type PatientForm,
} from './patients';

type View =
  | { kind: 'search' }
  | { kind: 'register'; mother?: PatientSummary }
  | { kind: 'patient'; id: string; notice?: string; seq: number }
  | { kind: 'edit'; patient: PatientDetail };

export function Reception({ lang, permissions }: { lang: Lang; permissions: readonly string[] }) {
  const canRegister = permissions.includes('PATIENT_REGISTER');
  const canMerge = permissions.includes('PATIENT_MERGE');
  const [view, setView] = useState<View>({ kind: 'search' });
  const [query, setQuery] = useState('');
  const top = useRef<HTMLHeadingElement>(null);
  // The patient view focuses its own heading once the record has loaded.
  useEffect(() => { if (view.kind === 'register' || view.kind === 'edit') top.current?.focus(); }, [view]);

  const open = (id: string, notice?: string) => setView((v) => ({ kind: 'patient', id, notice, seq: v.kind === 'patient' ? v.seq + 1 : 0 }));
  const back = <button type="button" className="btn ghost" onClick={() => setView({ kind: 'search' })}>{t('backToSearch', lang)}</button>;

  switch (view.kind) {
    case 'search':
      return (
        <section aria-labelledby="find-h">
          <div className="row-between">
            <h2 id="find-h">{t('findPatient', lang)}</h2>
            {canRegister && <button type="button" className="btn primary" onClick={() => setView({ kind: 'register' })}>{t('registerNew', lang)}</button>}
          </div>
          <PatientSearch lang={lang} query={query} setQuery={setQuery} label={t('findPatient', lang)} hint={t('findPatientHint', lang)}
            action={(p) => <button type="button" className="btn" onClick={() => open(p.id)}>{t('openRecord', lang)}<span className="sr-only"> {p.fullName}</span></button>} />
        </section>
      );
    case 'register':
      return (
        <section aria-labelledby="reg-h">
          <div className="row-between"><h2 id="reg-h" ref={top} tabIndex={-1}>{t('registerNew', lang)}</h2>{back}</div>
          <RegisterForm lang={lang} mother={view.mother} onOpen={open} onCancel={() => setView({ kind: 'search' })}
            onDone={(p) => open(p.id, `${t('registered', lang)} ${p.number}`)} />
        </section>
      );
    case 'patient':
      return (
        <section aria-labelledby="pat-h">
          <PatientView key={`${view.id}-${view.seq}`} lang={lang} id={view.id} notice={view.notice} headingRef={top} back={back}
            canRegister={canRegister} canMerge={canMerge} onOpen={open}
            onEdit={(patient) => setView({ kind: 'edit', patient })}
            onRegisterBaby={(m) => setView({ kind: 'register', mother: m })} />
        </section>
      );
    case 'edit':
      return (
        <section aria-labelledby="edit-h">
          <div className="row-between">
            <h2 id="edit-h" ref={top} tabIndex={-1}>{t(view.patient.unknown ? 'identify' : 'edit', lang)}: {view.patient.number}</h2>
            {back}
          </div>
          <EditForm lang={lang} patient={view.patient} onCancel={() => open(view.patient.id)}
            onDone={(p) => open(p.id, t('savedChanges', lang))} onReload={(p) => setView({ kind: 'edit', patient: p })} />
        </section>
      );
  }
}

// ------------------------------------------------------------------ search

function useDebounced<T>(value: T, ms: number): T {
  const [v, setV] = useState(value);
  useEffect(() => { const h = setTimeout(() => setV(value), ms); return () => clearTimeout(h); }, [value, ms]);
  return v;
}

type Found = { state: 'idle' } | { state: 'loading' } | { state: 'done'; list: PatientSummary[] } | { state: 'error'; message: string };

function usePatientSearch(query: string, lang: Lang): Found {
  const q = useDebounced(query.trim(), 300);
  const [found, setFound] = useState<Found>({ state: 'idle' });
  useEffect(() => {
    if (q.length < 2) { setFound({ state: 'idle' }); return; }
    let live = true;
    setFound({ state: 'loading' });
    searchPatients({ q, limit: 20 })
      .then((r) => { if (live) setFound({ state: 'done', list: r.data as PatientSummary[] }); })
      .catch((e) => { if (live) setFound({ state: 'error', message: problemText(e, lang) }); });
    return () => { live = false; };
  }, [q, lang]);
  return found;
}

export function PatientSearch({ lang, query, setQuery, label, hint, action, filter }: {
  lang: Lang; query: string; setQuery: (q: string) => void; label: string; hint?: string;
  action: (p: PatientSummary) => ReactNode; filter?: (p: PatientSummary) => boolean;
}) {
  const id = useId();
  const found = usePatientSearch(query, lang);
  const list = found.state === 'done' ? found.list.filter(filter ?? (() => true)) : [];
  return (
    <div className="search">
      <div className="field">
        <label htmlFor={id}>{label}</label>
        <input id={id} type="search" value={query} onChange={(e) => setQuery(e.target.value)} autoComplete="off"
          aria-describedby={hint ? `${id}-hint` : undefined} lang={lang} />
        {hint && <p id={`${id}-hint`} className="hint">{hint}</p>}
      </div>
      <p role="status" className="muted small">
        {found.state === 'loading' ? t('searching', lang)
          : found.state === 'done' ? (list.length ? `${list.length} ${t('matchesFound', lang)}` : t('noMatches', lang)) : ''}
      </p>
      {found.state === 'error' && <p role="alert" className="notice">{found.message}</p>}
      {list.length > 0 && <PatientList lang={lang} list={list} action={action} />}
    </div>
  );
}

function PatientList({ lang, list, action, showReasons }: {
  lang: Lang; list: PatientSummary[]; action: (p: PatientSummary) => ReactNode; showReasons?: boolean;
}) {
  return (
    <ul className="results">
      {list.map((p) => (
        <li key={p.id}>
          <div>
            <strong>{p.fullName}</strong>
            {p.unknown && <span className="pill warn">{t('tagUnknown', lang)}</span>}
            {p.newborn && <span className="pill">{t('tagNewborn', lang)}</span>}
            {p.guardianMissing && <span className="pill warn">{t('tagNoGuardian', lang)}</span>}
            <div className="muted small">
              {[p.number, sexText(p.sex, lang), ageText(p, lang), p.phone ? localMobile(p.phone) : t('noPhone', lang), p.locality]
                .filter(Boolean).join(' · ')}
            </div>
            {showReasons && p.reasons && p.reasons.length > 0 && (
              <div className="small reasons">{p.reasons.map((r) => reasonText(r, lang)).join(', ')}</div>
            )}
          </div>
          {action(p)}
        </li>
      ))}
    </ul>
  );
}

// ------------------------------------------------------------------ register

function RegisterForm({ lang, mother, onOpen, onCancel, onDone }: {
  lang: Lang; mother?: PatientSummary; onOpen: (id: string) => void; onCancel: () => void; onDone: (p: PatientDetail) => void;
}) {
  const [f, setF] = useState<PatientForm>(() => ({ ...emptyForm(lang), ...(mother ? { mode: 'newborn' as Mode, mother } : {}) }));
  const set = (patch: Partial<PatientForm>) => setF((old) => ({ ...old, ...patch }));
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [dupes, setDupes] = useState<PatientSummary[]>([]);
  const [motherQuery, setMotherQuery] = useState('');
  const errorRef = useRef<HTMLParagraphElement>(null);

  // EC-02: look for the same person while the form is being filled.
  const probe = useDebounced(duplicateCheckReady(f)
    ? JSON.stringify({ fullName: f.fullName.trim(), sex: f.sex || undefined, phone: f.phone.trim() || undefined,
      ...(f.onlyAge ? { ageYears: f.age ? Number(f.age) : undefined } : { dateOfBirth: f.dateOfBirth || undefined }) })
    : '', 400);
  useEffect(() => {
    if (!probe) { setDupes([]); return; }
    let live = true;
    findPossibleDuplicates(JSON.parse(probe))
      .then((r) => { if (live) setDupes(r.data as PatientSummary[]); })
      .catch(() => { /* the save checks again */ });
    return () => { live = false; };
  }, [probe]);
  useEffect(() => { set({ confirmedNew: false }); }, [probe]);
  useEffect(() => { if (error) errorRef.current?.focus(); }, [error]);

  const needsConfirm = f.mode === 'regular' && dupes.length > 0;
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const problem = formError(f, needsConfirm);
    if (problem) { setError(t(problem, lang)); return; }
    setBusy(true); setError(null);
    try {
      const r = await registerPatient(toNewPatient(f));
      onDone(r.data as PatientDetail);
    } catch (err) {
      setError(problemText(err, lang));
      setBusy(false);
    }
  };

  const modes: { m: Mode; k: Key }[] = [{ m: 'regular', k: 'kindRegular' }, { m: 'unknown', k: 'kindUnknown' }, { m: 'newborn', k: 'kindNewborn' }];
  return (
    <form className="form" onSubmit={submit} noValidate>
      <fieldset className="choices">
        <legend>{t('patientKind', lang)}</legend>
        {modes.map(({ m, k }) => (
          <label key={m} className="choice">
            <input type="radio" name="mode" value={m} checked={f.mode === m} onChange={() => set({ mode: m })} /> {t(k, lang)}
          </label>
        ))}
      </fieldset>
      {f.mode === 'unknown' && <p className="hint">{t('unknownLead', lang)}</p>}
      {f.mode === 'newborn' && <p className="hint">{t('newbornLead', lang)}</p>}

      {f.mode === 'newborn' && (
        f.mother ? (
          <div className="picked">
            <span>{t('mother', lang)}: <strong>{f.mother.fullName}</strong> · {f.mother.number}</span>
            <button type="button" className="btn ghost" onClick={() => set({ mother: null })}>{t('change', lang)}</button>
          </div>
        ) : (
          <PatientSearch lang={lang} query={motherQuery} setQuery={setMotherQuery} label={t('findMother', lang)}
            filter={(p) => p.sex !== 'MALE' && !p.unknown}
            action={(p) => <button type="button" className="btn" onClick={() => set({ mother: p })}>{t('chooseMother', lang)}<span className="sr-only"> {p.fullName}</span></button>} />
        )
      )}

      {f.mode !== 'unknown' && (
        <Text id="fullName" label={t(f.mode === 'newborn' ? 'babyNameOptional' : 'fullName', lang)} value={f.fullName}
          onChange={(v) => set({ fullName: v })} required={f.mode === 'regular'} lang={lang} autoComplete="off" />
      )}

      <SexChoice lang={lang} value={f.sex} onChange={(sex) => set({ sex })} />

      {f.mode === 'unknown' && (
        <Text id="age" label={t('aboutAge', lang)} value={f.age} onChange={(v) => set({ age: v })} inputMode="numeric" required lang={lang} />
      )}
      {f.mode === 'regular' && <BirthFields lang={lang} f={f} set={set} />}

      {f.mode !== 'unknown' && <ContactFields lang={lang} f={f} set={set} newborn={f.mode === 'newborn'} />}
      {f.mode === 'regular' && <CapacityFields lang={lang} f={f} set={set} />}
      {f.mode === 'regular' && formNeedsGuardian(f) && <GuardianFields lang={lang} f={f} set={set} />}
      {f.mode === 'newborn' && f.mother && (f.mother.ageYears ?? ADULT_AGE) >= ADULT_AGE && (
        <fieldset className="group">
          <legend>{t('motherConsent', lang)}</legend>
          <ConsentFields lang={lang} consent={f.consent} idChecked={f.idChecked} name="newborn-consent"
            onConsent={(consent) => set({ consent })} onIdChecked={(idChecked) => set({ idChecked })} />
        </fieldset>
      )}

      {needsConfirm && (
        <div className="dupes" role="region" aria-labelledby="dupes-h">
          <h3 id="dupes-h">{t('possibleDuplicates', lang)}</h3>
          <p>{t('possibleDuplicatesLead', lang)}</p>
          <PatientList lang={lang} list={dupes} showReasons
            action={(p) => <button type="button" className="btn" onClick={() => onOpen(p.id)}>{t('openRecord', lang)}<span className="sr-only"> {p.fullName}</span></button>} />
          <label className="choice">
            <input type="checkbox" checked={f.confirmedNew} onChange={(e) => set({ confirmedNew: e.target.checked })} /> {t('thisIsNew', lang)}
          </label>
        </div>
      )}

      {error && <p role="alert" className="notice" tabIndex={-1} ref={errorRef}>{error}</p>}
      <div className="actions">
        <button className="btn primary" type="submit" disabled={busy}>{t(busy ? 'saving' : 'register', lang)}</button>
        <button className="btn ghost" type="button" onClick={onCancel}>{t('cancel', lang)}</button>
      </div>
    </form>
  );
}

// ------------------------------------------------------------------ shared fields

function Text({ id, label, value, onChange, hint, required, type = 'text', inputMode, lang, autoComplete }: {
  id: string; label: string; value: string; onChange: (v: string) => void; hint?: string; required?: boolean;
  type?: string; inputMode?: 'numeric' | 'tel' | 'text'; lang: Lang; autoComplete?: string;
}) {
  return (
    <div className="field">
      <label htmlFor={id}>{label}{required && <span className="req"> ({t('required', lang)})</span>}</label>
      <input id={id} type={type} value={value} onChange={(e) => onChange(e.target.value)} inputMode={inputMode}
        aria-required={required || undefined} aria-describedby={hint ? `${id}-hint` : undefined} autoComplete={autoComplete} />
      {hint && <p id={`${id}-hint`} className="hint">{hint}</p>}
    </div>
  );
}

function SexChoice({ lang, value, onChange }: { lang: Lang; value: string; onChange: (s: PatientForm['sex']) => void }) {
  return (
    <fieldset className="choices">
      <legend>{t('sex', lang)} <span className="req">({t('required', lang)})</span></legend>
      {SEXES.map((s) => (
        <label key={s} className="choice">
          <input type="radio" name="sex" value={s} checked={value === s} onChange={() => onChange(s)} /> {sexText(s, lang)}
        </label>
      ))}
    </fieldset>
  );
}

function BirthFields({ lang, f, set }: { lang: Lang; f: PatientForm; set: (p: Partial<PatientForm>) => void }) {
  return (
    <>
      <label className="choice">
        <input type="checkbox" checked={f.onlyAge} onChange={(e) => set({ onlyAge: e.target.checked })} /> {t('onlyAgeKnown', lang)}
      </label>
      {f.onlyAge
        ? <Text id="age" label={t('ageYears', lang)} value={f.age} onChange={(v) => set({ age: v })} inputMode="numeric" required lang={lang} />
        : <Text id="dob" label={t('dateOfBirth', lang)} type="date" value={f.dateOfBirth} onChange={(v) => set({ dateOfBirth: v })} required lang={lang} />}
    </>
  );
}

function ContactFields({ lang, f, set, newborn }: { lang: Lang; f: PatientForm; set: (p: Partial<PatientForm>) => void; newborn?: boolean }) {
  return (
    <>
      {!newborn && (
        <>
          <Text id="phone" label={t('mobile', lang)} hint={t('mobileHint', lang)} type="tel" inputMode="tel" value={f.phone}
            onChange={(v) => set({ phone: v })} lang={lang} autoComplete="off" />
          {f.phone.trim() && (
            <div className="field">
              <label htmlFor="rel">{t('whosePhone', lang)}</label>
              <select id="rel" value={f.phoneRelation} onChange={(e) => set({ phoneRelation: e.target.value as PatientForm['phoneRelation'] })}>
                {RELATIONS.map((r) => <option key={r} value={r}>{t(`rel${r}` as Key, lang)}</option>)}
              </select>
            </div>
          )}
          <Text id="locality" label={t('locality', lang)} value={f.locality} onChange={(v) => set({ locality: v })} lang={lang} />
        </>
      )}
      <div className="field">
        <label htmlFor="plang">{t('preferredLanguage', lang)}</label>
        <select id="plang" value={f.language} onChange={(e) => set({ language: e.target.value as Lang })}>
          {LANGS.map((l) => <option key={l} value={l} lang={l}>{LANG_NAMES[l]}</option>)}
        </select>
      </div>
      <Text id="allergies" label={t('allergies', lang)} hint={t('allergiesHint', lang)} value={f.allergies}
        onChange={(v) => set({ allergies: v })} lang={lang} />
    </>
  );
}

function CapacityFields({ lang, f, set }: { lang: Lang; f: PatientForm; set: (p: Partial<PatientForm>) => void }) {
  return (
    <>
      <label className="choice">
        <input type="checkbox" checked={f.lacksCapacity} onChange={(e) => set({ lacksCapacity: e.target.checked })} /> {t('lacksCapacity', lang)}
      </label>
      {f.lacksCapacity && (
        <Text id="capacity-note" label={t('capacityNote', lang)} value={f.capacityNote} onChange={(v) => set({ capacityNote: v })} required lang={lang} />
      )}
    </>
  );
}

function ConsentFields({ lang, consent, idChecked, onConsent, onIdChecked, name }: {
  lang: Lang; consent: Consent; idChecked: boolean; onConsent: (c: Consent) => void; onIdChecked: (b: boolean) => void; name: string;
}) {
  return (
    <>
      <fieldset className="choices">
        <legend>{t('consentHow', lang)}</legend>
        {CONSENTS.map((c) => (
          <label key={c || 'none'} className="choice">
            <input type="radio" name={name} value={c} checked={consent === c} onChange={() => onConsent(c)} />{' '}
            {t(c ? (`consent${c}` as Key) : 'consentNone', lang)}
          </label>
        ))}
      </fieldset>
      {consent && (
        <label className="choice">
          <input type="checkbox" checked={idChecked} onChange={(e) => onIdChecked(e.target.checked)} /> {t('idChecked', lang)}
        </label>
      )}
    </>
  );
}

function KinSelect({ lang, id, value, onChange }: { lang: Lang; id: string; value: Kin; onChange: (k: Kin) => void }) {
  return (
    <div className="field">
      <label htmlFor={id}>{t('relationIs', lang)}</label>
      <select id={id} value={value} onChange={(e) => onChange(e.target.value as Kin)}>
        {KINS.map((k) => <option key={k} value={k}>{t(`kin${k}` as Key, lang)}</option>)}
      </select>
    </div>
  );
}

/** EC-07 on the registration form: the guardian of a child or of a patient who cannot decide. */
function GuardianFields({ lang, f, set }: { lang: Lang; f: PatientForm; set: (p: Partial<PatientForm>) => void }) {
  return (
    <fieldset className="group">
      <legend>{t('guardianSection', lang)}</legend>
      <p className="hint">{t('guardianLead', lang)}</p>
      <Text id="guardian-name" label={t('guardianName', lang)} value={f.guardianName} onChange={(v) => set({ guardianName: v })} lang={lang} autoComplete="off" />
      {f.guardianName.trim() && (
        <>
          <KinSelect lang={lang} id="guardian-kin" value={f.guardianKin} onChange={(guardianKin) => set({ guardianKin })} />
          <Text id="guardian-phone" label={t('guardianPhone', lang)} hint={f.phone.trim() ? t('guardianPhoneHint', lang) : undefined}
            type="tel" inputMode="tel" value={f.guardianPhone} onChange={(v) => set({ guardianPhone: v })} lang={lang} autoComplete="off" />
          <ConsentFields lang={lang} consent={f.consent} idChecked={f.idChecked} name="guardian-consent"
            onConsent={(consent) => set({ consent })} onIdChecked={(idChecked) => set({ idChecked })} />
        </>
      )}
    </fieldset>
  );
}

// ------------------------------------------------------------------ one patient

function PatientView({ lang, id, notice, headingRef, back, canRegister, canMerge, onOpen, onEdit, onRegisterBaby }: {
  lang: Lang; id: string; notice?: string; headingRef: React.RefObject<HTMLHeadingElement | null>; back: ReactNode;
  canRegister: boolean; canMerge: boolean; onOpen: (id: string, notice?: string) => void;
  onEdit: (p: PatientDetail) => void; onRegisterBaby: (mother: PatientSummary) => void;
}) {
  const [p, setP] = useState<PatientDetail | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    let live = true;
    getPatient(id).then((r) => { if (live) setP(r.data as PatientDetail); }).catch((e) => { if (live) setError(problemText(e, lang)); });
    return () => { live = false; };
  }, [id, lang]);
  useEffect(() => { if (p) headingRef.current?.focus(); }, [p, headingRef]);

  if (error) return <>{back}<p role="alert" className="notice">{error}</p></>;
  if (!p) return <p role="status" className="muted">{t('loading', lang)}</p>;
  const merged = !!p.mergedIntoId;
  const asSummary: PatientSummary = { id: p.id, number: p.number, fullName: p.fullName, sex: p.sex, ageYears: p.ageYears,
    ageEstimated: p.birthDateEstimated, phone: p.phone, locality: p.locality, unknown: p.unknown, newborn: !!p.newbornOfId };

  return (
    <>
      <div className="row-between">
        <h2 id="pat-h" ref={headingRef} tabIndex={-1}>{p.fullName}</h2>
        {back}
      </div>
      {notice && <p role="status" className="success">{notice}</p>}
      <p>
        {p.unknown && <span className="pill warn">{t('tagUnknown', lang)}</span>}
        {p.newbornOfId && <span className="pill">{t('tagNewborn', lang)}</span>}
        {merged && <span className="pill warn">{t('tagMerged', lang)}</span>}
        {p.minor && p.needsGuardian && !p.lacksCapacity && <span className="pill">{t('tagChild', lang)}</span>}
        {p.lacksCapacity && <span className="pill warn">{t('tagNoCapacity', lang)}</span>}
      </p>
      {p.guardianMissing && !merged && <p className="notice" role="note">{t('guardianMissingWarn', lang)}</p>}
      <dl className="facts">
        <dt>{t('patientNumber', lang)}</dt><dd className="mono">{p.number}</dd>
        <dt>{t('sex', lang)}</dt><dd>{sexText(p.sex, lang)}</dd>
        <dt>{t('age', lang)}</dt><dd>{ageText(p, lang)}{p.birthDate && !p.birthDateEstimated ? ` · ${p.birthDate}` : ''}</dd>
        <dt>{t('mobile', lang).replace(/ \(.*\)$/, '')}</dt>
        <dd>{p.phone ? `${localMobile(p.phone)}${p.phoneRelation ? ` · ${t(`rel${p.phoneRelation}` as Key, lang)}` : ''}` : t('noPhone', lang)}</dd>
        <dt>{t('locality', lang)}</dt><dd>{p.locality || '—'}</dd>
        <dt>{t('preferredLanguage', lang)}</dt><dd>{LANG_NAMES[p.preferredLanguage]}</dd>
        <dt>{t('allergies', lang)}</dt><dd>{p.allergies.length ? p.allergies.join(', ') : t('none', lang)}</dd>
        {p.lacksCapacity && <><dt>{t('capacityNote', lang)}</dt><dd>{p.capacityNote}</dd></>}
        <dt>{t('registeredOn', lang)}</dt><dd>{new Date(p.registeredAt).toLocaleDateString(lang === 'en' ? 'en-IN' : `${lang}-IN`)}</dd>
        {p.registeredVia === 'SELF_QR' && <><dt>{t('srHow', lang)}</dt><dd>{t('srByQr', lang)}</dd></>}
        {p.abhaStatus && p.abhaStatus !== 'NONE' && <>{/* DEV-024: kept for ABDM linking later */}
          <dt>{t('srAbha', lang)}</dt>
          <dd>{[p.abhaNumber && p.abhaNumber.replace(/^(\d{2})(\d{4})(\d{4})(\d{4})$/, '$1-$2-$3-$4'), p.abhaAddress].filter(Boolean).join(' · ')}
            {p.abhaStatus === 'SELF_DECLARED' && <span className="muted small"> ({t('srSelfDeclared', lang)})</span>}</dd>
        </>}
      </dl>
      {p.newbornOfId && <p><button type="button" className="btn ghost" onClick={() => onOpen(p.newbornOfId!)}>{t('mother', lang)}</button></p>}

      {!merged && canRegister && (
        <div className="actions">
          <button type="button" className="btn primary" onClick={() => onEdit(p)}>{t(p.unknown ? 'identify' : 'edit', lang)}</button>
          {p.sex === 'FEMALE' && !p.unknown && (p.ageYears ?? 0) >= 12 && (
            <button type="button" className="btn" onClick={() => onRegisterBaby(asSummary)}>{t('registerBaby', lang)}</button>
          )}
        </div>
      )}
      {merged && <p><button type="button" className="btn" onClick={() => onOpen(p.mergedIntoId!)}>{t('openSurvivor', lang)}</button></p>}
      {!merged && <FamilyPanel lang={lang} p={p} canChange={canRegister} onOpen={onOpen} onChanged={(n) => onOpen(p.id, n)} />}
      {!merged && <CoveragePanel key={`cv-${p.id}`} lang={lang} patientId={p.id} canChange={canRegister} />}   {/* DEV-070 */}
      {!merged && <PrivacyPanel key={p.id} lang={lang} patientId={p.id} preferred={p.preferredLanguage} canChange={canRegister} />}   {/* DEV-045 */}
      {canMerge && <MergePanel lang={lang} p={p} onChanged={(n) => onOpen(p.id, n)} />}
    </>
  );
}

// ------------------------------------------------------------------ family and guardians (DEV-023)

function FamilyPanel({ lang, p, canChange, onOpen, onChanged }: {
  lang: Lang; p: PatientDetail; canChange: boolean; onOpen: (id: string) => void; onChanged: (notice: string) => void;
}) {
  const [links, setLinks] = useState<PatientLink[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [adding, setAdding] = useState(false);
  useEffect(() => {
    let live = true;
    listPatientLinks(p.id).then((r) => { if (live) setLinks(r.data as PatientLink[]); }).catch((e) => { if (live) setError(problemText(e, lang)); });
    return () => { live = false; };
  }, [p.id, lang]);

  return (
    <section className="panel" aria-labelledby="family-h">
      <h3 id="family-h" className="plain">{t('familyTitle', lang)}</h3>
      {error && <p role="alert" className="notice">{error}</p>}
      {links && links.length === 0 && <p className="muted">{t('noLinks', lang)}</p>}
      {links && links.length > 0 && (
        <ul className="results">
          {links.map((l) => (
            <LinkRow key={l.id} lang={lang} patientId={p.id} l={l} canChange={canChange} onOpen={onOpen} onChanged={onChanged} />
          ))}
        </ul>
      )}
      {canChange && !adding && (
        <button type="button" className="btn" onClick={() => setAdding(true)}>{t('addLink', lang)}</button>
      )}
      {canChange && adding && (
        <AddLinkForm lang={lang} p={p} onCancel={() => setAdding(false)} onDone={() => onChanged(t('linkAdded', lang))} />
      )}
    </section>
  );
}

function LinkRow({ lang, patientId, l, canChange, onOpen, onChanged }: {
  lang: Lang; patientId: string; l: PatientLink; canChange: boolean; onOpen: (id: string) => void; onChanged: (n: string) => void;
}) {
  const [mode, setMode] = useState<'none' | 'consent' | 'end'>('none');
  const [consent, setConsent] = useState<Consent>('SIGNED_FORM');
  const [idChecked, setIdChecked] = useState(false);
  const [reason, setReason] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const run = async (fn: () => Promise<unknown>, notice: string) => {
    setBusy(true); setError(null);
    try { await fn(); onChanged(notice); } catch (e) { setError(problemText(e, lang)); setBusy(false); }
  };
  const who = l.reverse && l.guardian ? t('guardianOf', lang) : t(`kin${l.relation}` as Key, lang);
  return (
    <li className="stack">
      <div className="row-between">
        <div>
          <strong>{l.name}</strong> · {who}
          {l.guardian && !l.reverse && <span className="pill">{t('tagGuardian', lang)}</span>}
          {l.appAccess && <span className="pill">{t('tagAppAccess', lang)}</span>}
          {l.guardian && !l.reverse && !l.consentMethod && <span className="pill warn">{t('tagConsentMissing', lang)}</span>}
          <div className="muted small">
            {[l.relatedNumber, l.phone ? localMobile(l.phone) : '', l.consentMethod ? t(`consent${l.consentMethod}` as Key, lang) : '']
              .filter(Boolean).join(' · ')}
          </div>
        </div>
        <div className="actions">
          {l.relatedPatientId && l.relatedPatientId !== patientId && (
            <button type="button" className="btn ghost" onClick={() => onOpen(l.relatedPatientId!)}>{t('openRecord', lang)}<span className="sr-only"> {l.name}</span></button>
          )}
          {canChange && l.guardian && !l.reverse && !l.consentMethod && mode === 'none' && (
            <button type="button" className="btn" onClick={() => setMode('consent')}>{t('recordConsent', lang)}<span className="sr-only"> {l.name}</span></button>
          )}
          {canChange && mode === 'none' && (
            <button type="button" className="btn ghost" onClick={() => setMode('end')}>{t('endLink', lang)}<span className="sr-only"> {l.name}</span></button>
          )}
        </div>
      </div>
      {mode === 'consent' && (
        <div className="form">
          <ConsentFields lang={lang} consent={consent} idChecked={idChecked} name={`consent-${l.id}`} onConsent={setConsent} onIdChecked={setIdChecked} />
          {error && <p role="alert" className="notice">{error}</p>}
          <div className="actions">
            <button type="button" className="btn primary" disabled={busy || !consent}
              onClick={() => {
                if (!idChecked) { setError(t('errIdCheck', lang)); return; }
                void run(() => recordGuardianConsent(patientId, l.id, { method: consent as 'SIGNED_FORM', identityChecked: true }), t('consentSaved', lang));
              }}>{t('recordConsent', lang)}</button>
            <button type="button" className="btn ghost" onClick={() => setMode('none')}>{t('cancel', lang)}</button>
          </div>
        </div>
      )}
      {mode === 'end' && (
        <div className="form">
          <Text id={`end-${l.id}`} label={t('endReason', lang)} value={reason} onChange={setReason} required lang={lang} />
          {error && <p role="alert" className="notice">{error}</p>}
          <div className="actions">
            <button type="button" className="btn primary" disabled={busy || !reason.trim()}
              onClick={() => void run(() => endPatientLink(patientId, l.id, { reason: reason.trim() }), t('linkEnded', lang))}>{t('confirmEnd', lang)}</button>
            <button type="button" className="btn ghost" onClick={() => setMode('none')}>{t('cancel', lang)}</button>
          </div>
        </div>
      )}
    </li>
  );
}

function AddLinkForm({ lang, p, onCancel, onDone }: { lang: Lang; p: PatientDetail; onCancel: () => void; onDone: () => void }) {
  const [byName, setByName] = useState(false);
  const [query, setQuery] = useState('');
  const [person, setPerson] = useState<PatientSummary | null>(null);
  const [name, setName] = useState('');
  const [phone, setPhone] = useState('');
  const [kin, setKin] = useState<Kin>(p.minor ? 'MOTHER' : 'RELATIVE');
  const [guardian, setGuardian] = useState(!!p.guardianMissing);
  const [consent, setConsent] = useState<Consent>('');
  const [idChecked, setIdChecked] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (byName ? !name.trim() : !person) { setError(t('errLinkPerson', lang)); return; }
    if (phone.trim() && !validMobile(phone)) { setError(t('errPhone', lang)); return; }
    const withConsent = guardian && consent;
    if (withConsent && !idChecked) { setError(t('errIdCheck', lang)); return; }
    const body: NewLink = {
      ...(byName ? { name: name.trim() } : { relatedPatientId: person!.id }),
      phone: phone.trim() || undefined, relation: kin, guardian,
      ...(withConsent ? { consentMethod: consent, identityChecked: true } : {}),
    };
    setBusy(true); setError(null);
    try { await addPatientLink(p.id, body); onDone(); } catch (err) { setError(problemText(err, lang)); setBusy(false); }
  };

  return (
    <form className="form" onSubmit={submit} noValidate aria-label={t('addLink', lang)}>
      <fieldset className="choices">
        <legend>{t('linkWho', lang)}</legend>
        <label className="choice"><input type="radio" name="link-who" checked={!byName} onChange={() => setByName(false)} /> {t('linkExisting', lang)}</label>
        <label className="choice"><input type="radio" name="link-who" checked={byName} onChange={() => setByName(true)} /> {t('linkByName', lang)}</label>
      </fieldset>
      {!byName && (person ? (
        <div className="picked">
          <span><strong>{person.fullName}</strong> · {person.number}</span>
          <button type="button" className="btn ghost" onClick={() => setPerson(null)}>{t('change', lang)}</button>
        </div>
      ) : (
        <PatientSearch lang={lang} query={query} setQuery={setQuery} label={t('findPerson', lang)} filter={(x) => x.id !== p.id && !x.unknown}
          action={(x) => <button type="button" className="btn" onClick={() => setPerson(x)}>{t('chooseThis', lang)}<span className="sr-only"> {x.fullName}</span></button>} />
      ))}
      {byName && <Text id="link-name" label={t('personName', lang)} value={name} onChange={setName} required lang={lang} autoComplete="off" />}
      <Text id="link-phone" label={t('personMobile', lang)} type="tel" inputMode="tel" value={phone} onChange={setPhone} lang={lang} autoComplete="off" />
      <KinSelect lang={lang} id="link-kin" value={kin} onChange={setKin} />
      {p.needsGuardian && (
        <label className="choice">
          <input type="checkbox" checked={guardian} onChange={(e) => setGuardian(e.target.checked)} /> {t('isGuardian', lang)}
        </label>
      )}
      {guardian && <ConsentFields lang={lang} consent={consent} idChecked={idChecked} name="link-consent" onConsent={setConsent} onIdChecked={setIdChecked} />}
      {error && <p role="alert" className="notice">{error}</p>}
      <div className="actions">
        <button className="btn primary" type="submit" disabled={busy}>{t(busy ? 'saving' : 'saveLink', lang)}</button>
        <button className="btn ghost" type="button" onClick={onCancel}>{t('cancel', lang)}</button>
      </div>
    </form>
  );
}

function MergePanel({ lang, p, onChanged }: { lang: Lang; p: PatientDetail; onChanged: (notice: string) => void }) {
  const [query, setQuery] = useState('');
  const [target, setTarget] = useState<PatientSummary | null>(null);
  const [reason, setReason] = useState('');
  const [confirming, setConfirming] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const run = async (fn: () => Promise<unknown>, notice: string) => {
    setBusy(true); setError(null);
    try { await fn(); onChanged(notice); } catch (e) { setError(problemText(e, lang)); setBusy(false); setConfirming(false); }
  };

  if (p.mergedIntoId) {
    return (
      <div className="panel">
        <Text id="unmerge-reason" label={t('reason', lang)} value={reason} onChange={setReason} lang={lang} />
        {error && <p role="alert" className="notice">{error}</p>}
        <button type="button" className="btn" disabled={busy}
          onClick={() => void run(() => unmergePatient(p.id, { reason: reason.trim() }), t('unmerged', lang))}>{t('unmerge', lang)}</button>
      </div>
    );
  }
  return (
    <details className="panel">
      <summary>{t('mergeTitle', lang)}</summary>
      <p className="hint">{t('mergeLead', lang)}</p>
      {target ? (
        <div className="picked">
          <span><strong>{target.fullName}</strong> · {target.number}</span>
          <button type="button" className="btn ghost" onClick={() => { setTarget(null); setConfirming(false); }}>{t('change', lang)}</button>
        </div>
      ) : (
        <PatientSearch lang={lang} query={query} setQuery={setQuery} label={t('findOther', lang)} filter={(x) => x.id !== p.id}
          action={(x) => <button type="button" className="btn" onClick={() => setTarget(x)}>{t('chooseThis', lang)}<span className="sr-only"> {x.fullName}</span></button>} />
      )}
      <Text id="merge-reason" label={t('reason', lang)} value={reason} onChange={setReason} required lang={lang} />
      {error && <p role="alert" className="notice">{error}</p>}
      {!confirming
        ? <button type="button" className="btn" disabled={!target || !reason.trim()} onClick={() => setConfirming(true)}>{t('merge', lang)}</button>
        : <button type="button" className="btn primary" disabled={busy}
            onClick={() => void run(() => mergePatient(p.id, { intoId: target!.id, reason: reason.trim() }), t('merged', lang))}>{t('confirmMerge', lang)}</button>}
    </details>
  );
}

// ------------------------------------------------------------------ edit / identify

function EditForm({ lang, patient, onCancel, onDone, onReload }: {
  lang: Lang; patient: PatientDetail; onCancel: () => void; onDone: (p: PatientDetail) => void; onReload: (p: PatientDetail) => void;
}) {
  const [f, setF] = useState<PatientForm>(() => formFrom(patient));
  const set = (patch: Partial<PatientForm>) => setF((old) => ({ ...old, ...patch }));
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const errorRef = useRef<HTMLParagraphElement>(null);
  useEffect(() => { if (error) errorRef.current?.focus(); }, [error]);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const problem = formError({ ...f, mode: 'regular' }, false);
    if (problem) { setError(t(problem, lang)); return; }
    setBusy(true); setError(null);
    try {
      const r = await updatePatient(patient.id, toUpdate(f, patient.version));
      onDone(r.data as PatientDetail);
    } catch (err) {
      setError(problemText(err, lang));
      setBusy(false);
      if (err instanceof Error && 'code' in err && (err as { code: string }).code === 'changed-by-someone-else') {
        const fresh = await getPatient(patient.id).catch(() => null);
        if (fresh) { onReload(fresh.data as PatientDetail); }
      }
    }
  };

  return (
    <form className="form" onSubmit={submit} noValidate>
      <Text id="fullName" label={t('fullName', lang)} value={f.fullName} onChange={(v) => set({ fullName: v })} required lang={lang} autoComplete="off" />
      <SexChoice lang={lang} value={f.sex} onChange={(sex) => set({ sex })} />
      <BirthFields lang={lang} f={f} set={set} />
      <ContactFields lang={lang} f={f} set={set} />
      <CapacityFields lang={lang} f={f} set={set} />
      {error && <p role="alert" className="notice" tabIndex={-1} ref={errorRef}>{error}</p>}
      <div className="actions">
        <button className="btn primary" type="submit" disabled={busy}>{t(busy ? 'saving' : 'save', lang)}</button>
        <button className="btn ghost" type="button" onClick={onCancel}>{t('cancel', lang)}</button>
      </div>
    </form>
  );
}

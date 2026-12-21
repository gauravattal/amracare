// DEV-020 /signup (handbook 9ag, 10.1 point 33): a new clinic sets itself up with no sign-in and no help.
// Step 1: the hospital, the first branch, the owner and their login name; a code goes to the owner's mobile.
// Step 2: the code and the owner's password. Then the login name is shown and the owner signs in as usual.
import { useId, useState, type FormEvent } from 'react';
import { ApiProblem } from '../api/client';
import { finishSignup, startSignup, type SignupFinished, type SignupStarted } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { LANG_NAMES, LANGS, saveLang, savedLang, t, type Key, type Lang } from '../i18n';

type Kind = 'CLINIC' | 'HOSPITAL' | 'NURSING_HOME' | 'DIAGNOSTIC_CENTRE';
const KINDS: readonly { value: Kind; label: Key }[] = [
  { value: 'CLINIC', label: 'suKindClinic' }, { value: 'HOSPITAL', label: 'suKindHospital' },
  { value: 'NURSING_HOME', label: 'suKindNursing' }, { value: 'DIAGNOSTIC_CENTRE', label: 'suKindDiagnostic' },
];

/** The short name the server would make from the hospital's name (shown as a suggestion; the server decides). */
export function codeFrom(name: string): string {
  let a = name.normalize('NFKD').toLowerCase().replace(/[^a-z0-9]/g, '').replace(/^[0-9]+/, '');
  if (a.length > 14) a = a.slice(0, 14);
  return a.length >= 3 ? a : `clinic${a}`;
}

function problem(x: unknown, lang: Lang): string {
  const byCode: Record<string, Key> = {
    'bad-phone': 'suErrPhone', 'bad-code': 'suErrCode', 'bad-login-name': 'suErrLogin', 'code-taken': 'suErrCodeTaken',
    'signup-limit': 'suErrLimit', 'signup-code-wrong': 'suErrOtp', 'signup-expired': 'suErrExpired', 'signup-locked': 'suErrLocked',
    'weak-password': 'suErrPassword', 'login-name-taken': 'suErrLoginTaken', 'signup-done': 'suErrDone', 'signup-not-found': 'suErrExpired',
  };
  if (x instanceof ApiProblem && byCode[x.code]) return t(byCode[x.code], lang);
  if (x instanceof ApiProblem && x.status === 400) return t('suErrForm', lang);
  return t('suFailed', lang);
}

export function SignupPage() {
  const [lang, setLangState] = useState<Lang>(savedLang);
  const setLang = (l: Lang) => { saveLang(l); setLangState(l); };
  const [started, setStarted] = useState<SignupStarted | null>(null);
  const [finished, setFinished] = useState<SignupFinished | null>(null);
  const lid = useId();
  return (
    <main id="main" className="centered">
      <div className="card signup">
        <div className="brand"><span>{t('appName', lang)}</span></div>
        <h1>{t('suTitle', lang)}</h1>
        {!started && <StepOne lang={lang} onStarted={setStarted} />}
        {started && !finished && <StepTwo lang={lang} s={started} onFinished={setFinished} onRestart={() => setStarted(null)} />}
        {finished && (
          <div role="region" aria-labelledby={`${lid}-done`}>
            <h2 id={`${lid}-done`} className="plain">{fill(t('suDoneTitle', lang), { hospital: finished.hospital })}</h2>
            <p>{t('suDoneLogin', lang)}</p>
            <p className="big-code mono" aria-label={t('suLoginName', lang)}>{finished.username}</p>
            <p className="muted">{t('suDoneNext', lang)}</p>
            <a className="btn primary wide" href="/">{t('suSignInNow', lang)}</a>
          </div>
        )}
        <div className="field">
          <label htmlFor={lid}>{t('language', lang)}</label>
          <select id={lid} value={lang} onChange={(e) => setLang(e.target.value as Lang)}>
            {LANGS.map((l) => <option key={l} value={l}>{LANG_NAMES[l]}</option>)}
          </select>
        </div>
      </div>
    </main>
  );
}

function StepOne({ lang, onStarted }: { lang: Lang; onStarted: (s: SignupStarted) => void }) {
  const [f, setF] = useState({ hospitalName: '', kind: 'CLINIC' as Kind, city: 'Amravati', branchName: '', ownerName: '', ownerPhone: '', loginName: '', code: '' });
  const [codeTouched, setCodeTouched] = useState(false);
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const id = useId();
  const code = codeTouched ? f.code : (f.hospitalName.trim() ? codeFrom(f.hospitalName) : '');
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value });
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const missing = (['hospitalName', 'branchName', 'ownerName', 'ownerPhone', 'loginName', 'city'] as const).find((k) => !f[k].trim());
    if (missing) { setErr(t('suErrMissing', lang)); return; }
    setBusy(true); setErr(null);
    try {
      onStarted((await startSignup({ hospitalName: f.hospitalName.trim(), kind: f.kind, city: f.city.trim(), branchName: f.branchName.trim(),
        ownerName: f.ownerName.trim(), ownerPhone: f.ownerPhone, loginName: f.loginName.trim().toLowerCase(), code: code || undefined, lang })).data as SignupStarted);
    } catch (x) { setErr(problem(x, lang)); }
    finally { setBusy(false); }
  };
  return (
    <form noValidate aria-label={t('suStepOne', lang)} onSubmit={(e) => void submit(e)} className="stack-gap">
      <p className="muted">{t('suLead', lang)}</p>
      <fieldset>
        <legend>{t('suHospital', lang)}</legend>
        <div className="field"><label htmlFor={`${id}-h`}>{t('suHospitalName', lang)}</label>
          <input id={`${id}-h`} value={f.hospitalName} onChange={set('hospitalName')} maxLength={120} autoComplete="organization" /></div>
        <div className="field"><label htmlFor={`${id}-k`}>{t('suKind', lang)}</label>
          <select id={`${id}-k`} value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value as Kind })}>
            {KINDS.map((k) => <option key={k.value} value={k.value}>{t(k.label, lang)}</option>)}
          </select></div>
        <div className="field"><label htmlFor={`${id}-c`}>{t('suCity', lang)}</label>
          <input id={`${id}-c`} value={f.city} onChange={set('city')} maxLength={60} /></div>
        <div className="field"><label htmlFor={`${id}-b`}>{t('suBranch', lang)}</label>
          <input id={`${id}-b`} value={f.branchName} onChange={set('branchName')} maxLength={120} placeholder={t('suBranchHint', lang)} /></div>
      </fieldset>
      <fieldset>
        <legend>{t('suOwner', lang)}</legend>
        <div className="field"><label htmlFor={`${id}-o`}>{t('suOwnerName', lang)}</label>
          <input id={`${id}-o`} value={f.ownerName} onChange={set('ownerName')} maxLength={120} autoComplete="name" /></div>
        <div className="field"><label htmlFor={`${id}-p`}>{t('suOwnerPhone', lang)}</label>
          <input id={`${id}-p`} value={f.ownerPhone} onChange={set('ownerPhone')} inputMode="tel" maxLength={14} autoComplete="tel-national" /></div>
        <div className="field"><label htmlFor={`${id}-s`}>{t('suShortName', lang)}</label>
          <input id={`${id}-s`} value={code} onChange={(e) => { setCodeTouched(true); setF({ ...f, code: e.target.value.toLowerCase() }); }} maxLength={20} className="mono" autoCapitalize="none" /></div>
        <div className="field"><label htmlFor={`${id}-l`}>{t('suLoginNameField', lang)}</label>
          <input id={`${id}-l`} value={f.loginName} onChange={set('loginName')} maxLength={31} autoCapitalize="none" autoComplete="username" className="mono" /></div>
        {code && f.loginName && <p className="muted small">{fill(t('suYourLogin', lang), { login: `${code}.${f.loginName.trim().toLowerCase()}` })}</p>}
      </fieldset>
      {err && <p role="alert" className="notice">{err}</p>}
      <button type="submit" className="btn primary wide" disabled={busy}>{t('suSendCode', lang)}</button>
      <p className="muted small"><a href="/">{t('suHaveLogin', lang)}</a></p>
    </form>
  );
}

function StepTwo({ lang, s, onFinished, onRestart }: { lang: Lang; s: SignupStarted; onFinished: (f: SignupFinished) => void; onRestart: () => void }) {
  const [code, setCode] = useState('');
  const [pw, setPw] = useState('');
  const [pw2, setPw2] = useState('');
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const id = useId();
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (!/^\d{6}$/.test(code.trim())) { setErr(t('suErrOtp', lang)); return; }
    if (pw.length < 10) { setErr(t('suErrPassword', lang)); return; }
    if (pw !== pw2) { setErr(t('suErrPasswordsDiffer', lang)); return; }
    setBusy(true); setErr(null);
    try { onFinished((await finishSignup(s.signupId, { code: code.trim(), password: pw })).data as SignupFinished); }
    catch (x) { setErr(problem(x, lang)); }
    finally { setBusy(false); }
  };
  return (
    <form noValidate aria-label={t('suStepTwo', lang)} onSubmit={(e) => void submit(e)} className="stack-gap">
      <p>{fill(t('suCodeSent', lang), { end: s.phoneEnd })}</p>
      <div className="field"><label htmlFor={`${id}-c`}>{t('suCodeField', lang)}</label>
        <input id={`${id}-c`} value={code} onChange={(e) => setCode(e.target.value)} inputMode="numeric" maxLength={6} autoComplete="one-time-code" className="mono" /></div>
      <p className="muted small">{fill(t('suYourLogin', lang), { login: s.username })}</p>
      <div className="field"><label htmlFor={`${id}-p`}>{t('suPassword', lang)}</label>
        <input id={`${id}-p`} type="password" value={pw} onChange={(e) => setPw(e.target.value)} autoComplete="new-password" maxLength={128} /></div>
      <div className="field"><label htmlFor={`${id}-q`}>{t('suPassword2', lang)}</label>
        <input id={`${id}-q`} type="password" value={pw2} onChange={(e) => setPw2(e.target.value)} autoComplete="new-password" maxLength={128} /></div>
      <p className="muted small">{t('suPasswordRule', lang)}</p>
      {err && <p role="alert" className="notice">{err}</p>}
      <button type="submit" className="btn primary wide" disabled={busy}>{t('suFinish', lang)}</button>
      <button type="button" className="btn ghost wide" onClick={onRestart}>{t('suStartAgain', lang)}</button>
    </form>
  );
}

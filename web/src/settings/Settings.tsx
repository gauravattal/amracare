// DEV-026A Settings: what patients WITHOUT the AmraCare app receive. Patients with the app always get messages there,
// free. SETTINGS_MANAGE (admin, owner); the server checks again (handbook 9j).
import { useEffect, useState, type FormEvent } from 'react';
import { getNotificationSettings, setNotificationSettings, SettingFallback, type Setting } from '../api/generated/amracare';
import { ApiProblem } from '../api/client';
import { t, type Key, type Lang } from '../i18n';
import { Displays } from './Displays';
import { BookingLinks } from './BookingLinks';
import { SelfRegLinks } from './SelfRegLinks';
import { BedDaySetting } from './BedDaySetting';
import { PackageSetup } from './PackageSetup';
import { PayerSetup } from './PayerSetup';
import { PreauthChecklist } from './PreauthChecklist';

const CHOICES: readonly { value: SettingFallback; label: Key; hint: Key }[] = [
  { value: 'NONE', label: 'fallbackNone', hint: 'fallbackNoneHint' },
  { value: 'SMS', label: 'fallbackSms', hint: 'fallbackSmsHint' },
  { value: 'WHATSAPP_SMS', label: 'fallbackWhatsApp', hint: 'fallbackWhatsAppHint' },
];

export function Settings({ lang, branchName }: { lang: Lang; branchName: string }) {
  const [saved, setSaved] = useState<Setting | null>(null);
  const [choice, setChoice] = useState<SettingFallback>('NONE');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState<string | null>(null);

  useEffect(() => {
    let live = true;
    getNotificationSettings()
      .then((r) => { if (live) { const s = r.data as Setting; setSaved(s); setChoice(s.fallback); } })
      .catch((e) => { if (live) setError(problem(e, lang)); });
    return () => { live = false; };
  }, [lang]);

  async function save(e: FormEvent) {
    e.preventDefault();
    setBusy(true); setError(null); setDone(null);
    try {
      const r = await setNotificationSettings({ fallback: choice });
      setSaved(r.data as Setting);
      setDone(t('saved', lang));
    } catch (err) {
      setError(problem(err, lang));
    } finally {
      setBusy(false);
    }
  }

  return (
    <>
    <section aria-labelledby="msg-settings-h">
      <h2 id="msg-settings-h">{t('patientMessages', lang)}</h2>
      <p className="muted">{t('patientMessagesLead', lang)}</p>
      {error && <p role="alert" className="notice">{error}</p>}
      {done && <p role="status" className="success">{done}</p>}
      {saved && (
        <form onSubmit={(e) => void save(e)} className="stack-gap">
          <fieldset className="choices">
            <legend>{t('withoutApp', lang)}</legend>
            {CHOICES.map((c) => (
              <label key={c.value} className="choice">
                <input type="radio" name="fallback" value={c.value} checked={choice === c.value} onChange={() => { setChoice(c.value); setDone(null); }} />
                <span>{t(c.label, lang)}<br /><span className="muted small">{t(c.hint, lang)}</span></span>
              </label>
            ))}
          </fieldset>
          <p className="muted small">{t('otpAlwaysPaid', lang)}</p>
          <div className="actions">
            <button type="submit" className="btn" disabled={busy || choice === saved.fallback}>{t('save', lang)}</button>
          </div>
        </form>
      )}
    </section>
    <Displays lang={lang} branchName={branchName} />
    <BookingLinks lang={lang} branchName={branchName} />   {/* DEV-047 */}
    <SelfRegLinks lang={lang} branchName={branchName} />   {/* DEV-024 */}
    <BedDaySetting lang={lang} branchName={branchName} />   {/* DEV-056 */}
    <PackageSetup lang={lang} />   {/* DEV-058 */}
    <PayerSetup lang={lang} />   {/* DEV-060 */}
    <PreauthChecklist lang={lang} />   {/* DEV-071 */}
    </>
  );
}

function problem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem && e.status === 403) return t('errDenied', lang);
  return t('errGeneric', lang);
}

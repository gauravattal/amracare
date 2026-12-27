// DEV-090 (handbook 9bg): on the Platform operations screen, patients' requests from the app to delete their
// AmraCare login. The engineer deletes the Keycloak user of that number (handbook), then marks the request done.
import { useEffect, useState } from 'react';
import { listLoginDeletions, loginDeletionDone, type LoginDeletion } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';

const when = (iso: string, lang: Lang) =>
  new Date(iso).toLocaleString(lang === 'en' ? 'en-IN' : `${lang}-IN`, { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Kolkata' });
const DAY = 86_400_000;

export function LoginDeletions({ lang }: { lang: Lang }) {
  const [list, setList] = useState<LoginDeletion[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const reload = () => listLoginDeletions().then((r) => setList(r.data as LoginDeletion[])).catch(() => setError(t('sptFailed', lang)));
  useEffect(() => { void reload(); }, []);   // eslint-disable-line react-hooks/exhaustive-deps
  const done = (x: LoginDeletion) => loginDeletionDone(x.id, { note: 'Keycloak user deleted' }).then(() => reload()).catch(() => setError(t('sptFailed', lang)));
  const open = (list ?? []).filter((x) => !x.doneAt);
  return (
    <section aria-labelledby="ld-h" className="stack-gap">
      <h3 id="ld-h">{t('ldTitle', lang)}</h3>
      <p className="muted">{t('ldLead', lang)}</p>
      {error && <p role="alert" className="notice">{error}</p>}
      {list && open.length === 0 && <p className="muted">{t('ldNone', lang)}</p>}
      <ul className="results" aria-label={t('ldTitle', lang)}>
        {open.map((x) => {
          const by = new Date(new Date(x.requestedAt).getTime() + 30 * DAY).toISOString();
          return (
            <li key={x.id} className="row-between">
              <span><strong>{x.phone}</strong><span className="muted small"> · {fill(t('ldAsked', lang), { at: when(x.requestedAt, lang), by: when(by, lang) })}{x.reason ? ` · ${x.reason}` : ''}</span></span>
              <button type="button" className="btn" onClick={() => void done(x)}>{t('ldDone', lang)}<span className="sr-only"> {x.phone}</span></button>
            </li>
          );
        })}
      </ul>
    </section>
  );
}

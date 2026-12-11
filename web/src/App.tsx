import { useState } from 'react';
import { t, type Lang, type Key } from './i18n';

// DEV-014 shell. Sign-in is a stand-in until Keycloak OTP login lands (DEV-007);
// the menu already follows the role that the token will carry.
const roles: Key[] = ['reception', 'doctor', 'nurse', 'pharmacy', 'billing', 'admin'];

export default function App() {
  const [lang, setLang] = useState<Lang>(() => (localStorage.getItem('lang') as Lang) || 'en');
  const [role, setRole] = useState<Key | null>(null);
  const switchLang = () => { const n = lang === 'en' ? 'mr' : 'en'; setLang(n); localStorage.setItem('lang', n); document.documentElement.lang = n; };

  return (
    <div className="shell">
      <header className="bar">
        <strong>{t('appName', lang)}</strong>
        <button className="link" onClick={switchLang}>{lang === 'en' ? 'मराठी' : 'English'}</button>
        {role && <button className="link" onClick={() => setRole(null)}>{t('signOut', lang)}</button>}
      </header>
      {!role ? (
        <main className="card">
          <h1>{t('signIn', lang)}</h1>
          <label>{t('phone', lang)}<input inputMode="numeric" autoComplete="tel" /></label>
          <p className="label">{t('role', lang)}</p>
          <div className="grid">
            {roles.map((r) => <button key={r} className="tile" onClick={() => setRole(r)}>{t(r, lang)}</button>)}
          </div>
        </main>
      ) : (
        <main className="card"><h1>{t(role, lang)}</h1><p>{t('comingSoon', lang)}</p></main>
      )}
    </div>
  );
}

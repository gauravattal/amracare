// DEV-028 waiting-room display (handbook 9k, 10.1 point 16): opened on a TV from a secret link /display/<code>, with no
// sign-in. Shows the branch's running OPD sessions: the token with the doctor (big) and the next ones. Numbers only,
// never names. Reloads every 5 s and keeps the last board when the network drops. After one tap ("Start display": the
// browser needs it for sound and full screen) a new call plays a chime and is spoken in the display's language.
import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiProblem } from '../api/client';
import { getDisplayBoard, type Board } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';
import { announcement, clockText, newCalls, SPEECH_LANG, type Seen } from './display';

const REFRESH_MS = 5_000;
const FLASH_MS = 12_000;

export function DisplayPage({ code }: { code: string }) {
  const [board, setBoard] = useState<Board | null>(null);
  const [state, setState] = useState<'loading' | 'ok' | 'offline' | 'bad'>('loading');
  const [started, setStarted] = useState(false);
  const [flash, setFlash] = useState<Record<string, number>>({});
  const seen = useRef<Seen | null>(null);
  const startedRef = useRef(false);
  const lang: Lang = (board?.language as Lang | undefined) ?? 'en';

  const load = useCallback(async () => {
    try {
      const r = await getDisplayBoard(code);
      const b = r.data as Board;
      const { calls, seen: next } = newCalls(seen.current, b.lines);
      seen.current = next;
      setBoard(b);
      setState('ok');
      if (calls.length) {
        const until = Date.now() + FLASH_MS;
        setFlash((f) => ({ ...f, ...Object.fromEntries(calls.map((c) => [c.sessionKey, until])) }));
        if (b.announce && startedRef.current) announce(calls.map((c) => announcement(c, b.language as Lang)), b.language as Lang);
      }
    } catch (e) {
      setState(e instanceof ApiProblem && e.status === 404 ? 'bad' : 'offline');
    }
  }, [code]);

  useEffect(() => {
    document.documentElement.lang = lang;
    document.title = board ? `${board.branch} · AmraCare` : 'AmraCare';
  }, [lang, board]);

  useEffect(() => {
    void load();
    const h = setInterval(() => void load(), REFRESH_MS);
    const tick = setInterval(() => setFlash((f) => Object.fromEntries(Object.entries(f).filter(([, u]) => u > Date.now()))), 1000);
    return () => { clearInterval(h); clearInterval(tick); };
  }, [load]);

  const start = () => {
    startedRef.current = true;
    setStarted(true);
    chime();                                              // unlocks sound; also tells staff the TV can play it
    void document.documentElement.requestFullscreen?.().catch(() => undefined);
  };

  if (state === 'bad') {
    return <main className="board"><p className="board-message" role="alert">{t('displayBadLink', lang)}</p></main>;
  }
  return (
    <main className="board" aria-labelledby="board-h">
      <header className="board-head">
        <h1 id="board-h">{board ? `${board.hospital} · ${board.branch}` : 'AmraCare'}</h1>
        {board && <p className="board-clock" aria-label={t('displayTime', lang)}>{clockText(board.now)}</p>}
      </header>
      {state === 'offline' && <p className="board-offline" role="status">{t('displayOffline', lang)}</p>}
      {state === 'loading' && <p className="board-message" role="status">{t('loading', lang)}</p>}
      {board && board.lines.length === 0 && <p className="board-message">{t('displayNone', lang)}</p>}
      <ul className="board-grid">
        {board?.lines.map((l) => (
          <li key={l.sessionKey} className={`board-card${flash[l.sessionKey] ? ' called' : ''}${l.closed ? ' closed' : ''}`}>
            <h2>{l.doctorName}</h2>
            <p className="board-sub">{[l.specialty, l.room].filter(Boolean).join(' · ')}</p>
            {l.movedToDoctor ? (
              <p className="board-note">{fill(t('displayMoved', lang), { doctor: l.movedToDoctor })}</p>
            ) : (
              <>
                <p className="board-now"><span className="board-label">{t('displayNow', lang)}</span>
                  <span className="board-number" aria-live="polite">{l.nowServing ?? '—'}</span></p>
                <p className="board-next"><span className="board-label">{t('displayNext', lang)}</span>
                  {l.next.length ? l.next.map((n) => <span key={n} className="board-chip">{n}</span>) : <span>—</span>}
                  {l.waitingCount > l.next.length && <span className="board-more">{fill(t('displayMore', lang), { n: l.waitingCount - l.next.length })}</span>}
                </p>
                {l.lateMinutes != null && <p className="board-note">{fill(t('displayLate', lang), { n: l.lateMinutes })}</p>}
              </>
            )}
          </li>
        ))}
      </ul>
      {!started && board?.announce && (
        <div className="board-start">
          <button type="button" className="btn primary" onClick={start}>{t('displayStart', lang)}</button>
          <p>{t('displayStartHint', lang)}</p>
        </div>
      )}
    </main>
  );
}

let audio: AudioContext | null = null;
function chime() {
  try {
    const Ctx = window.AudioContext ?? (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
    if (!Ctx) return;
    audio ??= new Ctx();
    const now = audio.currentTime;
    [660, 880].forEach((hz, i) => {
      const osc = audio!.createOscillator();
      const gain = audio!.createGain();
      osc.frequency.value = hz;
      gain.gain.setValueAtTime(0.0001, now + i * 0.35);
      gain.gain.exponentialRampToValueAtTime(0.4, now + i * 0.35 + 0.03);
      gain.gain.exponentialRampToValueAtTime(0.0001, now + i * 0.35 + 0.33);
      osc.connect(gain).connect(audio!.destination);
      osc.start(now + i * 0.35);
      osc.stop(now + i * 0.35 + 0.35);
    });
  } catch { /* no sound on this TV */ }
}

function announce(texts: string[], lang: Lang) {
  chime();
  const synth = window.speechSynthesis;
  if (!synth) return;
  const voice = synth.getVoices().find((v) => v.lang.replace('_', '-').startsWith(SPEECH_LANG[lang].slice(0, 2)));
  window.setTimeout(() => {
    for (const text of texts) {
      const u = new SpeechSynthesisUtterance(text);
      u.lang = SPEECH_LANG[lang];
      if (voice) u.voice = voice;
      u.rate = 0.9;
      synth.speak(u);
    }
  }, 800);
}

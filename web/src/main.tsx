import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { registerSW } from 'virtual:pwa-register';
import App from './App';
import { DisplayPage } from './display/DisplayPage';
import { displayCode } from './display/display';
import { SignupPage } from './signup/SignupPage';
import './styles.css';

// Installable app: the service worker keeps the app's own files for quick, offline-safe starts and updates itself.
registerSW({ immediate: true });
// DEV-028: a waiting-room display link opens the board alone, with no sign-in.
const code = displayCode(window.location.pathname);
// DEV-020: /signup is the public page where a new clinic sets itself up.
const signup = /^\/signup\/?$/.test(window.location.pathname);
createRoot(document.getElementById('root')!).render(<StrictMode>{code ? <DisplayPage code={code} /> : signup ? <SignupPage /> : <App />}</StrictMode>);

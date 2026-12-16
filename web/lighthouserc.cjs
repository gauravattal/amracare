// DEV-014 Lighthouse check of the sign-in page (the one page that opens without a login).
// Lighthouse 12+ has no PWA category any more; installability is tested in e2e/pwa.spec.ts instead.
// Needs a built app (pnpm build:e2e) and Chrome (CHROME_PATH, or Chrome found on the system).
module.exports = {
  ci: {
    collect: {
      startServerCommand: 'pnpm preview',
      startServerReadyPattern: 'localhost:4173',
      url: ['http://localhost:4173/'],
      numberOfRuns: 1,
      settings: {
        onlyCategories: ['accessibility', 'best-practices', 'performance'],
        chromeFlags: '--headless=new --no-sandbox',
        preset: 'desktop',
      },
    },
    assert: {
      assertions: {
        'categories:accessibility': ['error', { minScore: 0.95 }],
        'categories:best-practices': ['error', { minScore: 0.9 }],
        'categories:performance': ['warn', { minScore: 0.8 }],
      },
    },
    upload: { target: 'filesystem', outputDir: '.lighthouseci' },
  },
};

// DEV-015 design tokens, the same brand as the web app (handbook 10.3). Text contrast at least 4.5:1;
// every touch target at least 48 dp (Android guideline; also above Apple's 44 pt).
export const colors = {
  navy: '#1f2b4d',
  navy2: '#2c3b66',
  orange: '#f7941d', // accents only; too light for text on white
  ink: '#18202f',
  muted: '#4a5468',
  line: '#d5dae4',
  bg: '#f5f6f9',
  card: '#ffffff',
  danger: '#a1261b',
  dangerBg: '#fdecea',
  white: '#ffffff',
} as const;
export const space = { xs: 4, s: 8, m: 16, l: 24, xl: 32 } as const;
export const TAP = 48;
export const radius = 10;

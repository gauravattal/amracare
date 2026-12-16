import { defineConfig } from 'orval';

// DEV-015: the TypeScript client for the patient API, generated from ../api/openapi-patient.json (written by the
// backend's OpenApiSpecIT). Run `pnpm generate:api` after the API description changes and commit src/api/generated.
export default defineConfig({
  patient: {
    input: { target: '../api/openapi-patient.json' },
    output: {
      target: 'src/api/generated/patient.ts',
      client: 'fetch',
      mode: 'single',
      clean: true,
      override: { mutator: { path: 'src/api/client.ts', name: 'apiFetch' } },
    },
  },
});

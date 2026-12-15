import { defineConfig } from 'orval';

// DEV-013: the TypeScript client for the staff API, generated from ../api/openapi.json (written by the backend's
// OpenApiSpecIT). Run `pnpm generate:api` after the API description changes and commit src/api/generated.
export default defineConfig({
  amracare: {
    input: { target: '../api/openapi.json' },
    output: {
      target: 'src/api/generated/amracare.ts',
      client: 'fetch',
      mode: 'single',
      clean: true,
      override: { mutator: { path: 'src/api/client.ts', name: 'apiFetch' } },
    },
  },
});

import vue from '@vitejs/plugin-vue';
import { defineConfig } from 'vitest/config';

const server = process.env['SECONDPOST_URL'] ?? 'http://localhost:8080';

export default defineConfig({
  plugins: [vue()],
  // The web server allows fonts and pictures as files only, so nothing is built into the CSS.
  build: { assetsInlineLimit: 0 },
  server: { port: 5173, strictPort: true, proxy: { '/v1': server } },
  test: {
    environment: 'jsdom',
    include: ['src/**/*.test.ts'],
    setupFiles: ['src/test/setup.ts'],
    restoreMocks: true,
  },
});

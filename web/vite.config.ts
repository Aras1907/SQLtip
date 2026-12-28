import { defineConfig, loadEnv } from 'vite';

export default defineConfig(({ command, mode }) => {
  // Without these the site would build but every sign-in would fail.
  if (command === 'build' && mode === 'production') {
    const env = loadEnv(mode, import.meta.dirname, 'VITE_FIREBASE_');
    for (const key of ['VITE_FIREBASE_API_KEY', 'VITE_FIREBASE_APP_ID', 'VITE_FIREBASE_SENDER_ID']) {
      if (!env[key]) throw new Error(`${key} is missing: copy web/.env.example to web/.env.local and fill it in.`);
    }
  }
  return {
    build: { outDir: mode === 'e2e' ? 'dist-e2e' : 'dist', target: 'es2022', assetsInlineLimit: 0 },
    worker: { format: 'es' },
    optimizeDeps: { exclude: ['@sqlite.org/sqlite-wasm'] },
    server: { fs: { allow: ['..'] } },
    test: { include: ['test/*.test.ts'], maxWorkers: 1, fileParallelism: false, testTimeout: 30_000 },
  };
});

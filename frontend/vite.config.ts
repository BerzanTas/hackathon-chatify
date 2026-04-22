/// <reference types="vitest" />
import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';
import path from 'node:path';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  const backend = env.VITE_BACKEND_URL || 'http://localhost:8081';
  return {
    plugins: [react()],
    resolve: {
      alias: { '@': path.resolve(__dirname, './src') },
    },
    test: {
      environment: 'jsdom',
      globals: false,
      include: ['src/**/*.{test,spec}.{ts,tsx}'],
    },
    server: {
      port: 3000,
      strictPort: true,
      proxy: {
        '/auth': { target: backend, changeOrigin: true },
        '/rooms': { target: backend, changeOrigin: true },
        '/conversations': { target: backend, changeOrigin: true },
        '/messages': { target: backend, changeOrigin: true },
        '/attachments': { target: backend, changeOrigin: true },
        '/friendships': { target: backend, changeOrigin: true },
        '/blocks': { target: backend, changeOrigin: true },
        '/users': { target: backend, changeOrigin: true },
        '/dm': { target: backend, changeOrigin: true },
        '/actuator': { target: backend, changeOrigin: true },
        '/ws': { target: backend, ws: true, changeOrigin: true },
      },
    },
  };
});

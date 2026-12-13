import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import { resolve } from 'node:path';

export default defineConfig(({ command }) => ({
  plugins: [react()],
  // El proveedor de tokens de desarrollo solo entra al bundle si se pide (VITE_DEV_AUTH=true) o al usar `vite dev`.
  define: { __DEV_AUTH__: JSON.stringify(command === 'serve' || process.env.VITE_DEV_AUTH === 'true') },
  server: { port: 5173, strictPort: true },
  build: {
    rollupOptions: { input: { app: resolve(import.meta.dirname, 'index.html'), redirect: resolve(import.meta.dirname, 'redirect.html') } },
  },
}));

import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig({
  plugins: [react()],
  server: {
    host: '0.0.0.0',
    port: 3000,
    allowedHosts: 'all',
    proxy: {
      '/api': 'http://localhost:3000',
      '/transcode': 'http://localhost:3000',
      '/proxy': 'http://localhost:3000'
    }
  }
});

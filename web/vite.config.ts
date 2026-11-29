import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

// In ontwikkeling draait de Python-server apart (uvicorn op poort 8000); Vite stuurt /api door.
// In productie serveert de server zelf de gebouwde app uit web/dist.
export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: {
    port: 5173,
    host: true,
    proxy: {
      '/api': process.env.VRIJBAAN_API ?? 'http://localhost:8000',
    },
  },
});

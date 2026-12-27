import { defineConfig } from 'vite'

/** Im Entwicklungsmodus gehen /ws, /images und /skin an den laufenden Server. */
export default defineConfig({
  server: {
    proxy: {
      '/ws': { target: 'ws://localhost:8080', ws: true },
      '/images': 'http://localhost:8080',
      '/skin': 'http://localhost:8080',
    },
  },
  build: { target: 'es2022' },
})

import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

export default defineConfig({
  plugins: [react()],
  clearScreen: false,
  server: { port: 1430, strictPort: true, watch: { ignored: ['**/src-tauri/**', '**/helper/**'] } },
  build: { target: 'chrome120', chunkSizeWarningLimit: 6000 },
  worker: { format: 'es' },
})

import {defineConfig, loadEnv} from 'vite'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'

export default defineConfig(({mode}) => {
  const env = loadEnv(mode, '.', 'GK_')
  return {
    base: './',
    plugins: [react(), tailwindcss()],
    server: {
      host: '127.0.0.1', port: 5177, strictPort: true, cors: false,
      proxy: {'/api/': {target: env.GK_MANAGEMENT || 'http://127.0.0.1:18082', changeOrigin: true}}
    }
  }
})

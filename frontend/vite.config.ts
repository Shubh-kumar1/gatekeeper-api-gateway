import { defineConfig, loadEnv, type ProxyOptions } from 'vite'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, '.', 'GK_')
  const gateway = env.GK_GATEWAY || 'http://127.0.0.1:8080'
  const proxy: Record<string, ProxyOptions> = {
    '^/console-traffic$': {
      target: gateway,
      changeOrigin: true,
      headers: {'X-GateKeeper-Console-Key': env.GK_CONSOLE_KEY || ''},
      rewrite: () => '/_gatekeeper/traffic'
    },
    '/management/': {
      target: env.GK_MANAGEMENT || 'http://127.0.0.1:18082',
      changeOrigin: true,
      rewrite: path => path.slice('/management'.length)
    },
    '/gateway/': {
      target: gateway,
      changeOrigin: true,
      rewrite: path => path.slice('/gateway'.length)
    }
  }
  const local = {host: '127.0.0.1', cors: false, proxy, port: 5177, strictPort: true}
  return {plugins: [react(), tailwindcss()], server: local, preview: local}
})

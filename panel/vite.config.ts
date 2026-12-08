/// <reference types="vitest/config" />
import react from '@vitejs/plugin-react'
import { defineConfig, type ProxyOptions } from 'vite'

// The analysis server (`bin/chc serve`) binds 127.0.0.1:8787 and has no CORS headers, so the
// panel calls it same-origin through this proxy. changeOrigin stays off: the Host header must
// remain localhost, which the server accepts.
// Every /api request must carry the server's access token. The proxy adds it from CHC_SERVE_TOKEN,
// so the token never reaches the browser.
const serveToken = process.env.CHC_SERVE_TOKEN
const apiProxy: Record<string, ProxyOptions> = {
  '/api': {
    target: 'http://127.0.0.1:8787',
    configure: (proxy) => {
      proxy.on('proxyReq', (proxyReq) => {
        if (serveToken) proxyReq.setHeader('X-Chc-Token', serveToken)
      })
    },
  },
}

// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  server: { proxy: apiProxy },
  preview: { proxy: apiProxy },
  test: {
    globals: true,
    environment: 'jsdom',
  },
})

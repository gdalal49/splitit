import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { playwright } from '@vitest/browser-playwright';
import { VitePWA } from 'vite-plugin-pwa';
import { defineConfig } from 'vitest/config';

const backend = process.env.SPLITIT_DEV_BACKEND_URL ?? 'http://127.0.0.1:8081';

export default defineConfig(({ mode }) => ({
  plugins: [
    react(), tailwindcss(), VitePWA({
      disable: mode === 'test',
      strategies: 'injectManifest',
      srcDir: 'src',
      filename: 'sw.ts',
      injectRegister: false,
      includeManifestIcons: false,
      devOptions: { enabled: mode !== 'test', type: 'module' },
      injectManifest: {
        globPatterns: ['assets/**/*.{js,css}', 'fonts/*.woff2', 'icons/*.png', 'offline.{html,css,js}'],
      },
      manifest: {
        id: '/',
        name: 'SplitIt',
        short_name: 'SplitIt',
        description: 'Share group and direct expenses and record settlements.',
        start_url: '/',
        scope: '/',
        display: 'standalone',
        theme_color: '#f7f6f2',
        background_color: '#f7f6f2',
        icons: [
          { src: '/icons/app-192.png', sizes: '192x192', type: 'image/png', purpose: 'any' },
          { src: '/icons/app-512.png', sizes: '512x512', type: 'image/png', purpose: 'any' },
          { src: '/icons/app-maskable.png', sizes: '512x512', type: 'image/png', purpose: 'maskable' },
        ],
      },
    }),
  ],
  publicDir: mode === 'test' ? 'test-public' : undefined,
  server: {
    host: '127.0.0.1',
    port: 5173,
    strictPort: true,
    proxy: {
      '^/actuator/health$': backend,
      '/api': backend,
      '/oauth2': backend,
      '/login/oauth2': backend,
    },
  },
  test: {
    browser: {
      enabled: true,
      headless: true,
      provider: playwright(),
      instances: [{ browser: 'chromium' }],
    },
  },
}));

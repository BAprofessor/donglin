import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:8082',
        changeOrigin: true
      },
      '/swagger-ui.html': {
        target: 'http://127.0.0.1:8082',
        changeOrigin: true
      },
      '/v3': {
        target: 'http://127.0.0.1:8082',
        changeOrigin: true
      }
    }
  },
  build: {
    outDir: 'dist',
    emptyOutDir: true,
    target: process.env.VITE_NO_MINIFY === 'true' ? 'esnext' : 'es2020',
    minify: process.env.VITE_NO_MINIFY === 'true' ? false : 'esbuild',
    rollupOptions: {
      output: {
        manualChunks(id) {
          if (id.includes('node_modules/vue') || id.includes('node_modules/@vue')) {
            return 'vue-vendor'
          }
          if (id.includes('node_modules/element-plus')) {
            return 'element-plus'
          }
          if (id.includes('node_modules')) {
            return 'vendor'
          }
        }
      }
    }
  }
})

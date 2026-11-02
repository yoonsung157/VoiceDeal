import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// Node 타입 없이 환경변수를 읽는다(프론트 타입 검사는 브라우저 타입만 쓴다).
const env = (globalThis as { process?: { env: Record<string, string | undefined> } }).process?.env ?? {};

export default defineConfig({
  plugins: [react()],
  // VOICEDEAL_API_TARGET으로 다른 포트의 백엔드에 붙일 수 있다(예: 8080이 이미 쓰이는 미리보기).
  server: { port: 5173, strictPort: true, proxy: { '/api': { target: env.VOICEDEAL_API_TARGET ?? 'http://127.0.0.1:8080', ws: true } } },
});

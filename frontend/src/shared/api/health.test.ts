import { afterEach, expect, it, vi } from 'vitest';
import { checkHealth } from './health';

afterEach(() => vi.unstubAllGlobals());
it('정상 응답만 연결 성공으로 처리한다', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('{"status":"UP"}')));
  expect(await checkHealth(new AbortController().signal)).toBe(true);
});
it('정상 HTTP라도 예상하지 않은 응답은 연결 성공으로 처리하지 않는다', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('{"error":"unavailable"}')));
  expect(await checkHealth(new AbortController().signal)).toBe(false);
});
it('서버 오류는 호출자에게 전달한다', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('', { status: 503 })));
  await expect(checkHealth(new AbortController().signal)).rejects.toThrow();
});

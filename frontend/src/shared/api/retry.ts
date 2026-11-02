import { ApiError, UncertainError } from './client';

export interface SendDeps { wait: (ms: number) => Promise<void>; timeoutMs: number; retryDelaysMs: number[] }

async function withTimeout<T>(ms: number, run: (signal: AbortSignal) => Promise<T>): Promise<T> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), ms);
  try { return await run(controller.signal); } finally { clearTimeout(timer); }
}

/**
 * 같은 요청(같은 요청 ID·본문)을 응답이 확실해질 때까지 다시 보낸다.
 * 서버는 처리된 요청이면 저장된 결과를 돌려주므로 칩과 판은 한 번만 바뀐다.
 * 서버가 거절(ApiError)하면 처리되지 않았음이 확실하므로 바로 던진다.
 */
export async function sendSame<T>(deps: SendDeps, send: (signal: AbortSignal) => Promise<T>,
  onRetry?: (attempt: number) => void): Promise<T> {
  for (let attempt = 0; ; attempt++) {
    try {
      return await withTimeout(deps.timeoutMs, send);
    } catch (error) {
      if (error instanceof ApiError) throw error;
      if (attempt >= deps.retryDelaysMs.length) throw new UncertainError('결과를 아직 확인하지 못했어요.');
      onRetry?.(attempt + 1);
      await deps.wait(deps.retryDelaysMs[attempt]);
    }
  }
}

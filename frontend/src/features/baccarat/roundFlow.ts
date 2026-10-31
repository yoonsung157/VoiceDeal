import { ApiError, UncertainError, lookupRound, startRound } from './api';
import type { RoundResult, StartRequest } from './api';

/** 결과가 확정되지 않은 시작 요청. 새로고침 후에도 같은 요청 ID로 결과를 찾기 위해 저장한다. */
export interface PendingRound { userId: number; request: StartRequest }

export interface Storage { get(key: string): string | null; set(key: string, value: string): void; remove(key: string): void }
export interface FlowDeps {
  start: typeof startRound; lookup: typeof lookupRound; storage: Storage;
  wait: (ms: number) => Promise<void>; timeoutMs: number; retryDelaysMs: number[];
}

export const pendingKey = (userId: number) => `voicedeal.baccarat.pending.${userId}`;

export function readPending(storage: Storage, userId: number): PendingRound | null {
  try {
    const parsed: unknown = JSON.parse(storage.get(pendingKey(userId)) ?? 'null');
    if (typeof parsed === 'object' && parsed !== null && 'request' in parsed) return { userId, request: (parsed as PendingRound).request };
  } catch { /* 손상된 값은 무시한다 */ }
  return null;
}

async function withTimeout<T>(ms: number, run: (signal: AbortSignal) => Promise<T>): Promise<T> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), ms);
  try { return await run(controller.signal); } finally { clearTimeout(timer); }
}

/**
 * 시작 요청을 보낸다. 응답이 불확실하면 새 요청 ID를 만들지 않고 같은 요청을 다시 보낸다.
 * 서버는 처리된 요청이면 저장된 결과를, 아니면 그때 처리한 결과를 돌려주므로 칩은 한 번만 움직인다.
 * 서버가 거절(ApiError)하면 처리되지 않았음이 확실하므로 보관한 요청을 지운다.
 */
export async function playRound(deps: FlowDeps, pending: PendingRound, onRetry?: (attempt: number) => void): Promise<RoundResult> {
  const key = pendingKey(pending.userId);
  deps.storage.set(key, JSON.stringify(pending));
  for (let attempt = 0; ; attempt++) {
    try {
      const result = await withTimeout(deps.timeoutMs, (signal) => deps.start(pending.userId, pending.request, signal));
      deps.storage.remove(key);
      return result;
    } catch (error) {
      if (error instanceof ApiError) { deps.storage.remove(key); throw error; }
      if (attempt >= deps.retryDelaysMs.length) throw new UncertainError('결과를 아직 확인하지 못했어요.');
      onRetry?.(attempt + 1);
      await deps.wait(deps.retryDelaysMs[attempt]);
    }
  }
}

/**
 * 새로고침 전의 미확정 요청을 찾는다. 처리됐으면 결과를 돌려주고, 처리되지 않았으면 지운다.
 * 조회 자체가 실패하면 요청을 그대로 두어 다음에 다시 확인한다.
 */
export async function recoverPending(deps: FlowDeps, userId: number): Promise<{ result: RoundResult | null; pending: PendingRound | null }> {
  const pending = readPending(deps.storage, userId);
  if (!pending) return { result: null, pending: null };
  const result = await deps.lookup(userId, pending.request.requestId);
  deps.storage.remove(pendingKey(userId));
  return { result, pending };
}

import { ApiError, UncertainError } from '../../shared/api/client';
import type { Storage } from '../../shared/storage';
import { deal, lookupDeal } from './api';
import type { DealRequest, DealResult } from './api';

/** 결과가 확정되지 않은 판 요청. 새로고침 후에도 같은 요청 ID로 결과를 찾기 위해 사용자별로 저장한다. */
export interface PendingDeal { userId: number; request: DealRequest }

export interface FlowDeps {
  deal: typeof deal; lookup: typeof lookupDeal; storage: Storage;
  wait: (ms: number) => Promise<void>; timeoutMs: number; retryDelaysMs: number[];
}

export const pendingKey = (userId: number) => `voicedeal.dragontiger.pending.${userId}`;

export function readPending(storage: Storage, userId: number): PendingDeal | null {
  try {
    const parsed: unknown = JSON.parse(storage.get(pendingKey(userId)) ?? 'null');
    if (typeof parsed === 'object' && parsed !== null && 'request' in parsed) return { userId, request: (parsed as PendingDeal).request };
  } catch { /* 손상된 값은 무시한다 */ }
  return null;
}

async function withTimeout<T>(ms: number, run: (signal: AbortSignal) => Promise<T>): Promise<T> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), ms);
  try { return await run(controller.signal); } finally { clearTimeout(timer); }
}

/**
 * 판 요청을 보낸다. 응답이 불확실하면 새 요청 ID를 만들지 않고 같은 요청을 다시 보낸다(다이사이 rollFlow와 같은 방식).
 * 서버가 거절(ApiError)하면 처리되지 않았음이 확실하므로 보관한 요청을 지운다.
 */
export async function playDeal(deps: FlowDeps, pending: PendingDeal, onRetry?: (attempt: number) => void): Promise<DealResult> {
  const key = pendingKey(pending.userId);
  deps.storage.set(key, JSON.stringify(pending));
  for (let attempt = 0; ; attempt++) {
    try {
      const result = await withTimeout(deps.timeoutMs, (signal) => deps.deal(pending.request, signal));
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

/** 새로고침 전의 미확정 요청을 찾는다. 처리됐으면 결과를, 아니면 지운다. 조회가 실패하면 그대로 둔다. */
export async function recoverPending(deps: FlowDeps, userId: number): Promise<{ result: DealResult | null; pending: PendingDeal | null }> {
  const pending = readPending(deps.storage, userId);
  if (!pending) return { result: null, pending: null };
  const result = await deps.lookup(pending.request.requestId);
  deps.storage.remove(pendingKey(userId));
  return { result, pending };
}

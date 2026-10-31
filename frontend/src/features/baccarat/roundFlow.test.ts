import { expect, it, vi } from 'vitest';
import { ApiError, UncertainError } from '../../shared/api/client';
import type { Storage } from '../../shared/storage';
import type { RoundResult } from './api';
import { pendingKey, playRound, recoverPending } from './roundFlow';
import type { FlowDeps, PendingRound } from './roundFlow';

const card = { suit: 'SPADES', rank: 'NINE' };
const result: RoundResult = {
  requestId: 'r-1', roundId: 7, roundNo: 1, target: 'PLAYER', stake: 1000, playerCards: [card, card], bankerCards: [card, card],
  playerScore: 8, bankerScore: 8, winner: 'TIE', outcome: 'PUSH', payout: 1000, balanceAfter: 10_000,
};
const round: PendingRound = { userId: 1, request: { requestId: 'r-1', target: 'PLAYER', stake: 1000, expectedRoundNo: 0 } };

function memory(): Storage & { data: Map<string, string> } {
  const data = new Map<string, string>();
  return { data, get: (k) => data.get(k) ?? null, set: (k, v) => { data.set(k, v); }, remove: (k) => { data.delete(k); } };
}
function deps(overrides: Partial<FlowDeps>): FlowDeps {
  return { start: vi.fn(), lookup: vi.fn(), storage: memory(), wait: async () => {}, timeoutMs: 1000, retryDelaysMs: [0, 0], ...overrides };
}

it('응답이 불확실하면 같은 요청 ID와 본문으로 다시 보낸다', async () => {
  const start = vi.fn().mockRejectedValueOnce(new UncertainError('timeout')).mockResolvedValueOnce(result);
  const d = deps({ start });
  const retries: number[] = [];
  expect(await playRound(d, round, (n) => retries.push(n))).toEqual(result);
  expect(start).toHaveBeenCalledTimes(2);
  expect(start.mock.calls[1][1]).toBe(round.request);
  expect(retries).toEqual([1]);
  expect(d.storage.get(pendingKey(1))).toBeNull();
});
it('요청 중에는 미확정 요청을 보관해 새로고침 후 찾을 수 있게 한다', async () => {
  const storage = memory();
  let seen: string | null = null;
  const start = vi.fn(async () => { seen = storage.get(pendingKey(1)); return result; });
  await playRound(deps({ start, storage }), round);
  expect(JSON.parse(seen ?? '{}').request.requestId).toBe('r-1');
});
it('서버가 거절하면 재시도하지 않고 보관한 요청을 지운다', async () => {
  const storage = memory();
  const start = vi.fn().mockRejectedValue(new ApiError(409, 'INSUFFICIENT_BALANCE', '잔액이 부족합니다.'));
  await expect(playRound(deps({ start, storage }), round)).rejects.toMatchObject({ code: 'INSUFFICIENT_BALANCE' });
  expect(start).toHaveBeenCalledTimes(1);
  expect(storage.data.size).toBe(0);
});
it('재시도를 다 쓰면 결과 미확정으로 남기고 요청을 보관한다', async () => {
  const storage = memory();
  const start = vi.fn().mockRejectedValue(new UncertainError('offline'));
  await expect(playRound(deps({ start, storage }), round)).rejects.toBeInstanceOf(UncertainError);
  expect(start).toHaveBeenCalledTimes(3);
  expect(storage.get(pendingKey(1))).not.toBeNull();
});
it('새로고침 후 처리된 요청은 결과를, 처리되지 않은 요청은 지운 사실을 돌려준다', async () => {
  const storage = memory();
  storage.set(pendingKey(1), JSON.stringify(round));
  expect(await recoverPending(deps({ storage, lookup: vi.fn().mockResolvedValue(result) }), 1)).toEqual({ result, pending: round });
  expect(storage.data.size).toBe(0);

  storage.set(pendingKey(1), JSON.stringify(round));
  expect(await recoverPending(deps({ storage, lookup: vi.fn().mockResolvedValue(null) }), 1)).toEqual({ result: null, pending: round });
  expect(storage.data.size).toBe(0);
});
it('조회가 실패하면 미확정 요청을 지우지 않는다', async () => {
  const storage = memory();
  storage.set(pendingKey(1), JSON.stringify(round));
  await expect(recoverPending(deps({ storage, lookup: vi.fn().mockRejectedValue(new UncertainError('offline')) }), 1)).rejects.toThrow();
  expect(storage.get(pendingKey(1))).not.toBeNull();
});

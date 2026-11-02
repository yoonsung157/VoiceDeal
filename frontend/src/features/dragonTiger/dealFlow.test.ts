import { expect, it, vi } from 'vitest';
import { ApiError, UncertainError } from '../../shared/api/client';
import type { Storage } from '../../shared/storage';
import type { DealResult } from './api';
import { pendingKey, playDeal, recoverPending } from './dealFlow';
import type { FlowDeps, PendingDeal } from './dealFlow';

const result: DealResult = {
  requestId: 'd-1', roundId: 9, roundNo: 1,
  dragonCard: { suit: 'SPADES', rank: 'KING' }, tigerCard: { suit: 'HEARTS', rank: 'FOUR' },
  dragonRank: 13, tigerRank: 4, winner: 'DRAGON', suitedTie: false,
  bets: [{ spot: 'TIGER', stake: 500, outcome: 'LOSE', payout: 0 }], totalStake: 500, totalPayout: 0, balanceAfter: 9_500,
};
const pending: PendingDeal = { userId: 1, request: { requestId: 'd-1', bets: [{ spot: 'TIGER', stake: 500 }], expectedRoundNo: 0 } };

function memory(): Storage & { data: Map<string, string> } {
  const data = new Map<string, string>();
  return { data, get: (k) => data.get(k) ?? null, set: (k, v) => { data.set(k, v); }, remove: (k) => { data.delete(k); } };
}
function deps(overrides: Partial<FlowDeps>): FlowDeps {
  return { deal: vi.fn(), lookup: vi.fn(), storage: memory(), wait: async () => {}, timeoutMs: 1000, retryDelaysMs: [0, 0], ...overrides };
}

it('응답이 불확실하면 같은 요청을 다시 보내고 성공하면 보관한 요청을 지운다', async () => {
  const deal = vi.fn().mockRejectedValueOnce(new UncertainError('timeout')).mockResolvedValueOnce(result);
  const d = deps({ deal });
  expect(await playDeal(d, pending)).toEqual(result);
  expect(deal).toHaveBeenCalledTimes(2);
  expect(deal.mock.calls[1][0]).toBe(pending.request);
  expect(d.storage.get(pendingKey(1))).toBeNull();
});

it('서버 거절은 처리되지 않았으므로 요청을 지우고, 재시도가 끝나도 불확실하면 남긴다', async () => {
  const rejected = deps({ deal: vi.fn().mockRejectedValue(new ApiError(409, 'STALE_STATE', '바뀜')) });
  await expect(playDeal(rejected, pending)).rejects.toBeInstanceOf(ApiError);
  expect(rejected.storage.get(pendingKey(1))).toBeNull();

  const lost = deps({ deal: vi.fn().mockRejectedValue(new UncertainError('down')) });
  await expect(playDeal(lost, pending)).rejects.toBeInstanceOf(UncertainError);
  expect(lost.deal).toHaveBeenCalledTimes(3);
  expect(lost.storage.get(pendingKey(1))).not.toBeNull();
});

it('새로고침 뒤 남은 요청은 결과를 조회해 복원하고 지운다', async () => {
  const storage = memory();
  storage.set(pendingKey(1), JSON.stringify(pending));
  const d = deps({ storage, lookup: vi.fn().mockResolvedValue(result) });
  expect(await recoverPending(d, 1)).toEqual({ result, pending });
  expect(storage.get(pendingKey(1))).toBeNull();
  expect(await recoverPending(d, 1)).toEqual({ result: null, pending: null });
});

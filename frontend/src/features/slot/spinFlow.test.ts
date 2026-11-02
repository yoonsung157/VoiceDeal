import { expect, it, vi } from 'vitest';
import { ApiError, UncertainError } from '../../shared/api/client';
import type { Storage } from '../../shared/storage';
import type { SpinResult } from './api';
import { pendingKey, playSpin, recoverPending } from './spinFlow';
import type { FlowDeps, PendingSpin } from './spinFlow';

const result: SpinResult = {
  requestId: 's-1', roundId: 9, roundNo: 1, stake: 500, stops: [0, 4, 10],
  reels: [['CHERRY', 'CHERRY', 'LEMON'], ['BELL', 'CHERRY', 'BAR'], ['CHERRY', 'BELL', 'LEMON']],
  lineWins: [], totalMultiplier: 0, outcome: 'LOSE', payout: 0, balanceAfter: 9_500,
};
const pending: PendingSpin = { userId: 1, request: { requestId: 's-1', stake: 500, expectedRoundNo: 0 } };

function memory(): Storage & { data: Map<string, string> } {
  const data = new Map<string, string>();
  return { data, get: (k) => data.get(k) ?? null, set: (k, v) => { data.set(k, v); }, remove: (k) => { data.delete(k); } };
}
function deps(overrides: Partial<FlowDeps>): FlowDeps {
  return { spin: vi.fn(), lookup: vi.fn(), storage: memory(), wait: async () => {}, timeoutMs: 1000, retryDelaysMs: [0, 0], ...overrides };
}

it('응답이 불확실하면 같은 요청을 다시 보내고 성공하면 보관한 요청을 지운다', async () => {
  const spin = vi.fn().mockRejectedValueOnce(new UncertainError('timeout')).mockResolvedValueOnce(result);
  const d = deps({ spin });
  expect(await playSpin(d, pending)).toEqual(result);
  expect(spin).toHaveBeenCalledTimes(2);
  expect(spin.mock.calls[1][0]).toBe(pending.request);
  expect(d.storage.get(pendingKey(1))).toBeNull();
});

it('서버 거절은 처리되지 않았으므로 요청을 지우고, 재시도가 끝나도 불확실하면 남긴다', async () => {
  const rejected = deps({ spin: vi.fn().mockRejectedValue(new ApiError(409, 'STALE_STATE', '바뀜')) });
  await expect(playSpin(rejected, pending)).rejects.toBeInstanceOf(ApiError);
  expect(rejected.storage.get(pendingKey(1))).toBeNull();

  const lost = deps({ spin: vi.fn().mockRejectedValue(new UncertainError('down')) });
  await expect(playSpin(lost, pending)).rejects.toBeInstanceOf(UncertainError);
  expect(lost.spin).toHaveBeenCalledTimes(3);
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

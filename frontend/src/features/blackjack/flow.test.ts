import { expect, it, vi } from 'vitest';
import { ApiError, UncertainError } from '../../shared/api/client';
import { view } from './fixtures';
import { actionCost, addStake, isNewer, sendSame, stakeBlock } from './flow';

const deps = { wait: async () => {}, timeoutMs: 1000, retryDelaysMs: [0, 0] };

it('응답이 불확실하면 같은 요청을 다시 보내고, 끝내 모르면 미확정으로 남긴다', async () => {
  const send = vi.fn().mockRejectedValueOnce(new UncertainError('timeout')).mockResolvedValueOnce(view);
  const retries: number[] = [];
  expect(await sendSame(deps, send, (n) => retries.push(n))).toBe(view);
  expect(send).toHaveBeenCalledTimes(2);
  expect(retries).toEqual([1]);

  const lost = vi.fn().mockRejectedValue(new UncertainError('timeout'));
  await expect(sendSame(deps, lost)).rejects.toBeInstanceOf(UncertainError);
  expect(lost).toHaveBeenCalledTimes(3);
});
it('서버가 거절하면 다시 보내지 않는다', async () => {
  const send = vi.fn().mockRejectedValue(new ApiError(409, 'STALE_STATE', '바뀜'));
  await expect(sendSame(deps, send)).rejects.toMatchObject({ code: 'STALE_STATE' });
  expect(send).toHaveBeenCalledTimes(1);
});
it('시간 안에 응답이 없으면 요청을 끊고 다시 보낸다', async () => {
  vi.useFakeTimers();
  const send = vi.fn((signal: AbortSignal) => new Promise((_, reject) => {
    signal.addEventListener('abort', () => reject(new UncertainError('aborted')));
  }));
  const done = sendSame({ ...deps, retryDelaysMs: [] }, send).catch((e: unknown) => e);
  await vi.advanceTimersByTimeAsync(1000);
  expect(await done).toBeInstanceOf(UncertainError);
  vi.useRealTimers();
});
it('늦게 온 응답과 재전송 결과는 이미 진행된 화면을 덮어쓰지 않는다', () => {
  expect(isNewer(null, view)).toBe(true);
  expect(isNewer(view, { ...view, version: 1 })).toBe(true);
  expect(isNewer({ ...view, version: 1 }, view)).toBe(false);
  expect(isNewer(view, view)).toBe(false);
  expect(isNewer({ ...view, version: 5 }, { ...view, roundNo: 3, version: 0 })).toBe(true);
  expect(isNewer({ ...view, roundNo: 3 }, { ...view, version: 9 })).toBe(false);
});
it('베팅 금액은 잔액을 넘지 않고(최대 없음), 행동 추가 금액을 계산한다', () => {
  expect(addStake(9500, 1000, 50_000)).toBe(10_500);
  expect(addStake(40_000, 50_000, 50_000)).toBe(50_000);
  expect(addStake(0, 5000, 1250)).toBe(1200);
  expect(stakeBlock(0, 1000)).toBe('100칩 이상 걸어 주세요.');
  expect(stakeBlock(1000, 900)).toBe('잔액이 부족해요.');
  expect(stakeBlock(1000, 1000)).toBeNull();
  expect(actionCost(view, 'INSURE')).toBe(500);
  expect(actionCost(view, 'DOUBLE')).toBe(1000);
  expect(actionCost(view, 'SPLIT')).toBe(1000);
  expect(actionCost(view, 'HIT')).toBe(0);
});

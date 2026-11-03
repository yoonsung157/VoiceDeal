import { afterEach, expect, it, vi } from 'vitest';
import { hunt, isHuntResult } from './api';
import { CAVES, addChip, blockReason, huntPath, winPayout } from './caves';

afterEach(() => vi.unstubAllGlobals());
const result = {
  requestId: 'r', roundId: 4, roundNo: 1, cave: 2, stake: 1000,
  entryCave: 1, exitCave: 2, outcome: 'WIN', payout: 2900, balanceAfter: 11_900,
};
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

it('판 경로로 보내고 결과 형식을 검사한다', async () => {
  const fetch = vi.fn().mockResolvedValue(json(result));
  vi.stubGlobal('fetch', fetch);
  const request = { requestId: 'r', cave: 2 as const, stake: 1000, expectedRoundNo: 0 };
  expect(await hunt(request)).toEqual(result);
  expect(fetch.mock.calls[0][0]).toBe('/api/raccoon-hunt/rounds');
  expect(JSON.parse(fetch.mock.calls[0][1].body)).toEqual(request);
  expect(isHuntResult({ ...result, exitCave: 4 })).toBe(false);
  expect(isHuntResult({ ...result, cave: 0 })).toBe(false);
  expect(isHuntResult({ ...result, outcome: 'HALF' })).toBe(false);
});

it('맞히면 원금 포함 2.9배, 칩은 잔액까지 100 단위로 쌓는다(최대 없음)', () => {
  expect(winPayout(100)).toBe(290);
  expect(winPayout(10_000)).toBe(29_000);
  expect(addChip(0, 500)).toBe(500);
  expect(addChip(9_800, 1000)).toBe(10_800);
  expect(addChip(9_800, 1000, 10_000)).toBe(10_000);
  expect(addChip(10_000, 100, 10_000)).toBeNull();
});

it('동굴·금액·잔액 순서로 시작할 수 없는 이유를 알려 준다', () => {
  expect(blockReason(null, 100, 1000)).toMatch('동굴');
  expect(blockReason(1, 0, 1000)).toMatch('칩을 올려');
  expect(blockReason(1, 2000, 1000)).toMatch('잔액');
  expect(blockReason(3, 1000, 1000)).toBeNull();
});

it('땅굴 길은 들어간 동굴에서 시작해 나온 동굴에서 끝나고 제자리에 머무르지 않는다', () => {
  for (const entry of CAVES) {
    for (const exit of CAVES) {
      for (let seed = 0; seed < 20; seed++) {
        const path = huntPath(entry, exit, seed);
        expect(path[0]).toBe(entry);
        expect(path.at(-1)).toBe(exit);
        expect(path.length).toBeGreaterThanOrEqual(5);
        expect(path.length).toBeLessThanOrEqual(6);
        path.slice(1).forEach((cave, i) => expect(cave).not.toBe(path[i]));
      }
    }
  }
  expect(huntPath(1, 3, 7)).toEqual(huntPath(1, 3, 7));
});

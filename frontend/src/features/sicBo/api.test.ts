import { afterEach, expect, it, vi } from 'vitest';
import { UncertainError } from '../../shared/api/client';
import { isRollResult, lookupRoll, roll } from './api';
import { SPOTS, addChip, betList, betTotal, blockReason, spotInfo, totalOdds, winningSpots } from './spots';

afterEach(() => vi.unstubAllGlobals());
const result = {
  requestId: 'r', roundId: 4, roundNo: 1, dice: [2, 5, 2], total: 9, triple: false,
  bets: [{ spot: 'SMALL', stake: 1000, outcome: 'WIN', payout: 2000 }, { spot: 'DOUBLE_5', stake: 100, outcome: 'LOSE', payout: 0 }],
  totalStake: 1100, totalPayout: 2000, balanceAfter: 10_900,
};
const request = { requestId: 'r', bets: [{ spot: 'SMALL', stake: 1000 }, { spot: 'DOUBLE_5', stake: 100 }], expectedRoundNo: 0 };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

it('굴리기 경로로 보내고 결과 형식을 검사한다', async () => {
  const fetch = vi.fn().mockResolvedValue(json(result));
  vi.stubGlobal('fetch', fetch);
  expect(await roll(request)).toEqual(result);
  expect(fetch.mock.calls[0][0]).toBe('/api/sic-bo/rolls');
  expect(JSON.parse(fetch.mock.calls[0][1].body)).toEqual(request);
  expect(isRollResult({ ...result, dice: [2, 5] })).toBe(false);
  expect(isRollResult({ ...result, dice: [2, 7, 1] })).toBe(false);
  expect(isRollResult({ ...result, bets: [{ spot: 'TOTAL_3', stake: 100, outcome: 'WIN', payout: 0 }] })).toBe(false);
  expect(isRollResult({ ...result, bets: [] })).toBe(false);
});

it('서버 거절은 code를 가진 ApiError, 5xx는 미확정, 조회는 결과 또는 null', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ code: 'INVALID_BET', message: '확인' }, 400)));
  await expect(roll(request)).rejects.toMatchObject({ code: 'INVALID_BET', status: 400 });
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('', { status: 503 })));
  await expect(roll(request)).rejects.toBeInstanceOf(UncertainError);
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ requestId: 'r', actionType: 'SIC_BO_ROLL', response: result })));
  expect(await lookupRoll('r')).toEqual(result);
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ code: 'REQUEST_NOT_FOUND', message: '없음' }, 404)));
  expect(await lookupRoll('r')).toBeNull();
});

it('자리는 52개이고 이름과 배당을 보여 준다', () => {
  expect(SPOTS).toHaveLength(52);
  expect(new Set(SPOTS).size).toBe(52);
  expect([4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17].map(totalOdds)).toEqual([60, 30, 17, 12, 8, 6, 6, 6, 6, 8, 12, 17, 30, 60]);
  expect(spotInfo('TOTAL_10')).toEqual({ label: '합계 10', odds: '6:1' });
  expect(spotInfo('PAIR_25')).toEqual({ label: '2·5 조합', odds: '5:1' });
  expect(spotInfo('ANY_TRIPLE')).toEqual({ label: '아무 트리플', odds: '30:1' });
});

it('이기는 자리를 서버 규칙과 같게 고른다', () => {
  expect([...winningSpots([2, 5, 2])].sort()).toEqual(
    ['DOUBLE_2', 'ODD', 'PAIR_25', 'SINGLE_2', 'SINGLE_5', 'SMALL', 'TOTAL_9'].sort());
  // 트리플이면 대·소·홀·짝은 지고, 합계 3·18은 자리가 없다.
  expect([...winningSpots([6, 6, 6])].sort()).toEqual(['ANY_TRIPLE', 'DOUBLE_6', 'SINGLE_6', 'TRIPLE_6'].sort());
  expect(winningSpots([4, 4, 4]).has('TOTAL_12')).toBe(true);
});

it('칩은 자리마다 쌓이고 한 판 합계가 잔액을 넘지 않는다(최대 없음)', () => {
  let bets = addChip({}, 'BIG', 5000, 10_000)!;
  bets = addChip(bets, 'BIG', 1000, 10_000)!;
  bets = addChip(bets, 'TOTAL_4', 5000, 10_000)!;
  expect(bets).toEqual({ BIG: 6000, TOTAL_4: 4000 });
  expect(addChip(bets, 'SMALL', 100, 10_000)).toBeNull();
  expect(betTotal(bets)).toBe(10_000);
  expect(addChip(bets, 'SMALL', 100_000, 200_000)).toEqual({ BIG: 6000, TOTAL_4: 4000, SMALL: 100_000 });
  expect(betList({ TOTAL_4: 100, BIG: 200 })).toEqual([{ spot: 'BIG', stake: 200 }, { spot: 'TOTAL_4', stake: 100 }]);
  expect(blockReason({}, 1000)).toContain('자리를 골라');
  expect(blockReason({ BIG: 500 }, 400)).toContain('잔액');
  expect(blockReason({ BIG: 500 }, 500)).toBeNull();
});

import { afterEach, expect, it, vi } from 'vitest';
import { UncertainError } from '../../shared/api/client';
import { isSpinResult, lookupSpin, spin } from './api';

afterEach(() => vi.unstubAllGlobals());
const result = {
  requestId: 'r', roundId: 4, roundNo: 1, number: 17, color: 'BLACK',
  bets: [{ spot: '17', amount: 100, multiplier: 36, won: true, payout: 3600 }, { spot: 'RED', amount: 400, multiplier: 2, won: false, payout: 0 }],
  total: 500, outcome: 'WIN', payout: 3600, balanceAfter: 13_100,
};
const request = { requestId: 'r', bets: [{ spot: '17' as const, amount: 100 }], expectedRoundNo: 0 };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

it('룰렛 경로로 보내고 결과 형식을 검사한다', async () => {
  const fetch = vi.fn().mockResolvedValue(json(result));
  vi.stubGlobal('fetch', fetch);
  expect(await spin(request)).toEqual(result);
  expect(fetch.mock.calls[0][0]).toBe('/api/roulette/spins');
  expect(JSON.parse(fetch.mock.calls[0][1].body)).toEqual(request);
  expect(isSpinResult({ ...result, number: 37 })).toBe(false);
  expect(isSpinResult({ ...result, color: 'BLUE' })).toBe(false);
  expect(isSpinResult({ ...result, bets: [] })).toBe(false);
  expect(isSpinResult({ ...result, bets: [{ ...result.bets[0], spot: 'GREEN' }] })).toBe(false);
});

it('서버 거절은 code를 가진 ApiError, 5xx는 미확정, 조회는 결과 또는 null', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ code: 'INVALID_BETS', message: '베팅 확인' }, 400)));
  await expect(spin(request)).rejects.toMatchObject({ code: 'INVALID_BETS', status: 400 });
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('', { status: 503 })));
  await expect(spin(request)).rejects.toBeInstanceOf(UncertainError);
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ requestId: 'r', actionType: 'ROULETTE_SPIN', response: result })));
  expect(await lookupSpin('r')).toEqual(result);
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ code: 'REQUEST_NOT_FOUND', message: '없음' }, 404)));
  expect(await lookupSpin('r')).toBeNull();
});

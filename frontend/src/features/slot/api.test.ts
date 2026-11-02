import { afterEach, expect, it, vi } from 'vitest';
import { UncertainError } from '../../shared/api/client';
import { isSpinResult, lookupSpin, spin } from './api';
import { blockReason, stepStake, winningCells } from './paytable';

afterEach(() => vi.unstubAllGlobals());
const result = {
  requestId: 'r', roundId: 4, roundNo: 1, stake: 100, stops: [8, 8, 25],
  reels: [['CHERRY', 'SEVEN', 'CHERRY'], ['CHERRY', 'SEVEN', 'CHERRY'], ['LEMON', 'SEVEN', 'CHERRY']],
  lineWins: [{ line: 'MIDDLE', symbol: 'SEVEN', multiplier: 100, payout: 2000 }, { line: 'BOTTOM', symbol: 'CHERRY', multiplier: 5, payout: 100 }],
  totalMultiplier: 105, outcome: 'WIN', payout: 2100, balanceAfter: 12_000,
};
const request = { requestId: 'r', stake: 100, expectedRoundNo: 0 };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

it('스핀 경로로 보내고 결과 형식을 검사한다', async () => {
  const fetch = vi.fn().mockResolvedValue(json(result));
  vi.stubGlobal('fetch', fetch);
  expect(await spin(request)).toEqual(result);
  expect(fetch.mock.calls[0][0]).toBe('/api/slot/spins');
  expect(isSpinResult({ ...result, reels: result.reels.slice(0, 2) })).toBe(false);
  expect(isSpinResult({ ...result, reels: [['DRAGON', 'SEVEN', 'BAR'], ...result.reels.slice(1)] })).toBe(false);
  expect(isSpinResult({ ...result, lineWins: [{ line: 'ZIGZAG', symbol: 'SEVEN', multiplier: 100, payout: 1 }] })).toBe(false);
});

it('서버 거절은 code를 가진 ApiError, 5xx는 미확정, 조회는 결과 또는 null', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ code: 'INSUFFICIENT_BALANCE', message: '잔액이 부족합니다.' }, 409)));
  await expect(spin(request)).rejects.toMatchObject({ code: 'INSUFFICIENT_BALANCE', status: 409 });
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('', { status: 503 })));
  await expect(spin(request)).rejects.toBeInstanceOf(UncertainError);
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ requestId: 'r', actionType: 'SLOT_SPIN', response: result })));
  expect(await lookupSpin('r')).toEqual(result);
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ code: 'REQUEST_NOT_FOUND', message: '없음' }, 404)));
  expect(await lookupSpin('r')).toBeNull();
});

it('당첨 줄이 지나는 칸을 릴-행으로 표시한다', () => {
  if (!isSpinResult(result)) throw new Error('fixture');
  expect([...winningCells(result.lineWins)].sort()).toEqual(['0-1', '0-2', '1-1', '1-2', '2-1', '2-2']);
  expect([...winningCells([{ line: 'DIAGONAL_UP', symbol: 'BAR', multiplier: 40, payout: 800 }])]).toEqual(['0-2', '1-1', '2-0']);
});

it('스핀 금액은 100~10,000칩·100 단위이고 잔액 안에서만 돌린다', () => {
  expect(blockReason(100, 100)).toBeNull();
  expect(blockReason(150, 10_000)).toContain('100칩 단위');
  expect(blockReason(20_000, 50_000)).toContain('100~10,000');
  expect(blockReason(500, 400)).toContain('잔액');
  expect(stepStake(100, -100)).toBe(100);
  expect(stepStake(10_000, 100)).toBe(10_000);
  expect(stepStake(500, 100)).toBe(600);
});

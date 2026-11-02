import { afterEach, expect, it, vi } from 'vitest';
import { UncertainError } from '../../shared/api/client';
import { act, getState, isRoundView, startRound } from './api';
import { view } from './fixtures';

afterEach(() => vi.unstubAllGlobals());
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

it('판 상태 형식을 검사한다', () => {
  expect(isRoundView(view)).toBe(true);
  expect(isRoundView({ ...view, requestId: null })).toBe(true);
  expect(isRoundView({ ...view, phase: 'DEALING' })).toBe(false);
  expect(isRoundView({ ...view, allowedActions: ['SURRENDER'] })).toBe(false);
  expect(isRoundView({ ...view, hands: [] })).toBe(false);
  expect(isRoundView({ ...view, hands: [{ ...view.hands[0], outcome: 'DRAW' }] })).toBe(false);
  expect(isRoundView({ ...view, dealerCards: [] })).toBe(false);
});
it('시작·행동은 정해진 경로로 세션 쿠키와 함께 보낸다', async () => {
  const fetch = vi.fn().mockImplementation(async () => json(view));
  vi.stubGlobal('fetch', fetch);
  await startRound({ requestId: 'r', stake: 1000, expectedRoundNo: 1 });
  await act(4, { requestId: 'a', action: 'HIT', expectedVersion: 0 });
  expect(fetch.mock.calls.map((c) => c[0])).toEqual(['/api/blackjack/rounds', '/api/blackjack/rounds/4/actions']);
  expect(JSON.parse(fetch.mock.calls[1][1].body)).toEqual({ requestId: 'a', action: 'HIT', expectedVersion: 0 });
  expect(new Headers(fetch.mock.calls[0][1].headers).has('X-Dev-User-Id')).toBe(false);
  expect(fetch.mock.calls[0][1].credentials).toBe('same-origin');
});
it('상태 조회는 진행 중인 판이 없으면 round가 null이고, 형식이 틀리면 미확정 오류다', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ balance: 10_000, lastRoundNo: 0, round: null })));
  expect(await getState()).toEqual({ balance: 10_000, lastRoundNo: 0, round: null });
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ balance: 10_000, lastRoundNo: 1, round: { roundId: 1 } })));
  await expect(getState()).rejects.toBeInstanceOf(UncertainError);
});

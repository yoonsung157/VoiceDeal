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
it('시작·행동은 정해진 경로로 보내고 개발용 사용자 헤더를 붙인다', async () => {
  const fetch = vi.fn().mockImplementation(async () => json(view));
  vi.stubGlobal('fetch', fetch);
  await startRound(3, { requestId: 'r', stake: 1000, expectedRoundNo: 1 });
  await act(3, 4, { requestId: 'a', action: 'HIT', expectedVersion: 0 });
  expect(fetch.mock.calls.map((c) => c[0])).toEqual(['/api/blackjack/rounds', '/api/blackjack/rounds/4/actions']);
  expect(JSON.parse(fetch.mock.calls[1][1].body)).toEqual({ requestId: 'a', action: 'HIT', expectedVersion: 0 });
  expect(new Headers(fetch.mock.calls[0][1].headers).get('X-Dev-User-Id')).toBe('3');
});
it('상태 조회는 진행 중인 판이 없으면 round가 null이고, 형식이 틀리면 미확정 오류다', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ balance: 10_000, lastRoundNo: 0, round: null })));
  expect(await getState(1)).toEqual({ balance: 10_000, lastRoundNo: 0, round: null });
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ balance: 10_000, lastRoundNo: 1, round: { roundId: 1 } })));
  await expect(getState(1)).rejects.toBeInstanceOf(UncertainError);
});

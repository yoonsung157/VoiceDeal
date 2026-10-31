import { afterEach, expect, it, vi } from 'vitest';
import { ApiError, UncertainError } from '../../shared/api/client';
import { isRoundResult, lookupRound, startRound } from './api';
import { revealOrder } from './cards';

afterEach(() => vi.unstubAllGlobals());
const card = { suit: 'HEARTS', rank: 'KING' };
const round = {
  requestId: 'r', roundId: 1, roundNo: 1, target: 'BANKER', stake: 1000, playerCards: [card, card, card], bankerCards: [card, card],
  playerScore: 1, bankerScore: 6, winner: 'BANKER', outcome: 'WIN', payout: 1950, balanceAfter: 10_950,
};
const request = { requestId: 'r', target: 'BANKER' as const, stake: 1000, expectedRoundNo: 0 };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

it('개발용 사용자 헤더를 붙이고 결과 형식을 검사한다', async () => {
  const fetch = vi.fn().mockResolvedValue(json(round));
  vi.stubGlobal('fetch', fetch);
  expect(await startRound(3, request)).toEqual(round);
  expect(new Headers(fetch.mock.calls[0][1].headers).get('X-Dev-User-Id')).toBe('3');
  expect(isRoundResult({ ...round, playerCards: [card] })).toBe(false);
  expect(isRoundResult({ ...round, winner: 'DRAGON' })).toBe(false);
});
it('서버 거절은 code를 가진 ApiError, 네트워크·5xx는 미확정으로 구분한다', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ code: 'STALE_STATE', message: '게임 상태가 바뀌었습니다.' }, 409)));
  await expect(startRound(1, request)).rejects.toMatchObject({ code: 'STALE_STATE', status: 409 });
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('', { status: 502 })));
  await expect(startRound(1, request)).rejects.toBeInstanceOf(UncertainError);
  vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')));
  await expect(startRound(1, request)).rejects.toBeInstanceOf(UncertainError);
  expect(new ApiError(400, 'X', 'y')).toBeInstanceOf(Error);
});
it('요청 조회는 처리된 결과 또는 null을 돌려준다', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ requestId: 'r', actionType: 'BACCARAT_START', response: round })));
  expect(await lookupRound(1, 'r')).toEqual(round);
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ code: 'REQUEST_NOT_FOUND', message: '없음' }, 404)));
  expect(await lookupRound(1, 'r')).toBeNull();
});
it('카드는 실제 배분 순서대로 공개한다', () => {
  if (!isRoundResult(round)) throw new Error('fixture');
  expect(revealOrder(round).map((s) => `${s.side[0]}${s.index}`)).toEqual(['p0', 'b0', 'p1', 'b1', 'p2']);
});

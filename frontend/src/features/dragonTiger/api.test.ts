import { afterEach, expect, it, vi } from 'vitest';
import { UncertainError } from '../../shared/api/client';
import { deal, isDealResult, lookupDeal } from './api';
import { SPOTS, addChip, betList, betTotal, blockReason, cardRank } from './spots';

afterEach(() => vi.unstubAllGlobals());
const result = {
  requestId: 'r', roundId: 4, roundNo: 1,
  dragonCard: { suit: 'HEARTS', rank: 'SEVEN' }, tigerCard: { suit: 'CLUBS', rank: 'SEVEN' },
  dragonRank: 7, tigerRank: 7, winner: 'TIE', suitedTie: false,
  bets: [{ spot: 'DRAGON', stake: 1000, outcome: 'HALF', payout: 500 }, { spot: 'TIE', stake: 100, outcome: 'WIN', payout: 900 }],
  totalStake: 1100, totalPayout: 1400, balanceAfter: 10_300,
};
const request = { requestId: 'r', bets: [{ spot: 'DRAGON' as const, stake: 1000 }, { spot: 'TIE' as const, stake: 100 }], expectedRoundNo: 0 };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

it('판 경로로 보내고 결과 형식을 검사한다', async () => {
  const fetch = vi.fn().mockResolvedValue(json(result));
  vi.stubGlobal('fetch', fetch);
  expect(await deal(request)).toEqual(result);
  expect(fetch.mock.calls[0][0]).toBe('/api/dragon-tiger/rounds');
  expect(JSON.parse(fetch.mock.calls[0][1].body)).toEqual(request);
  expect(isDealResult({ ...result, winner: 'PLAYER' })).toBe(false);
  expect(isDealResult({ ...result, dragonRank: 14 })).toBe(false);
  expect(isDealResult({ ...result, tigerCard: null })).toBe(false);
  expect(isDealResult({ ...result, bets: [{ spot: 'BANKER', stake: 100, outcome: 'WIN', payout: 200 }] })).toBe(false);
  expect(isDealResult({ ...result, bets: [{ spot: 'TIE', stake: 100, outcome: 'PUSH', payout: 100 }] })).toBe(false);
  expect(isDealResult({ ...result, bets: [] })).toBe(false);
});

it('서버 거절은 code를 가진 ApiError, 5xx는 미확정, 조회는 결과 또는 null', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ code: 'INVALID_BET', message: '확인' }, 400)));
  await expect(deal(request)).rejects.toMatchObject({ code: 'INVALID_BET', status: 400 });
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('', { status: 503 })));
  await expect(deal(request)).rejects.toBeInstanceOf(UncertainError);
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ requestId: 'r', actionType: 'DRAGON_TIGER_DEAL', response: result })));
  expect(await lookupDeal('r')).toEqual(result);
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json({ code: 'REQUEST_NOT_FOUND', message: '없음' }, 404)));
  expect(await lookupDeal('r')).toBeNull();
});

it('카드 서열은 A가 1, K가 13이다', () => {
  expect(['ACE', 'TEN', 'JACK', 'QUEEN', 'KING'].map(cardRank)).toEqual([1, 10, 11, 12, 13]);
});

it('칩은 자리마다 쌓이고 한 판 합계 10,000칩을 넘지 않는다', () => {
  let bets = addChip({}, 'DRAGON', 5000)!;
  bets = addChip(bets, 'DRAGON', 1000)!;
  bets = addChip(bets, 'TIE', 5000)!;
  expect(bets).toEqual({ DRAGON: 6000, TIE: 4000 });
  expect(addChip(bets, 'TIGER', 100)).toBeNull();
  expect(betTotal(bets)).toBe(10_000);
  // 요청은 판 위 순서(드래곤·타이·같은 무늬 타이·타이거)로 보낸다.
  expect(betList({ TIGER: 100, DRAGON: 200 })).toEqual([{ spot: 'DRAGON', stake: 200 }, { spot: 'TIGER', stake: 100 }]);
  expect(SPOTS).toEqual(['DRAGON', 'TIE', 'SUITED_TIE', 'TIGER']);
});

it('시작할 수 없는 이유를 알려 준다', () => {
  expect(blockReason({}, 10_000)).toContain('자리를 골라');
  expect(blockReason({ DRAGON: 1000 }, 500)).toContain('잔액이 부족');
  expect(blockReason({ DRAGON: 1000 }, 1000)).toBeNull();
});

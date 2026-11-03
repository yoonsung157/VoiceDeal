import { expect, it } from 'vitest';
import { isTableView } from '../liveTable/api';
import { isBaccaratRound } from './api';
import { revealOrder } from './cards';

const card = { suit: 'HEARTS', rank: 'KING' };
const round = { playerCards: [card, card, card], bankerCards: [card, card], playerScore: 1, bankerScore: 6, winner: 'BANKER' };
const view = {
  game: 'BACCARAT', phase: 'SHOWING', roundId: 3, roundNo: 2, phaseEndsAt: '2026-11-03T05:00:08Z', settledAt: '2026-11-03T05:00:00Z',
  serverNow: '2026-11-03T05:00:01Z', bettingSeconds: 15, shoeNo: 1, newShoe: false, cardsLeft: 400, watchers: 2,
  totals: [{ spot: 'BANKER', amount: 1000, players: 1 }], myBets: [{ spot: 'BANKER', stake: 1000, outcome: 'WIN', payout: 1950 }],
  result: round, balance: 10_950, road: ['PLAYER'],
};

it('결과와 테이블 상태 형식을 검사한다', () => {
  expect(isBaccaratRound(round)).toBe(true);
  expect(isBaccaratRound({ ...round, playerCards: [card] })).toBe(false);
  expect(isBaccaratRound({ ...round, winner: 'DRAGON' })).toBe(false);
  expect(isTableView(view, isBaccaratRound)).toBe(true);
  expect(isTableView({ ...view, phase: 'DONE' }, isBaccaratRound)).toBe(false);
  expect(isTableView({ ...view, result: null, myBets: [{ spot: 'BANKER', stake: 1000, outcome: null, payout: null }] }, isBaccaratRound)).toBe(true);
});

it('카드는 실제 배분 순서대로 공개한다', () => {
  expect(revealOrder(round).map((s) => `${s.side[0]}${s.index}`)).toEqual(['p0', 'b0', 'p1', 'b1', 'p2']);
});

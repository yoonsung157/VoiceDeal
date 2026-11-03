import { expect, it } from 'vitest';
import { betResults, isDragonTigerRound } from './api';
import { revealState } from './useDragonTiger';

const card = { suit: 'HEARTS', rank: 'SEVEN' };
const round = { dragon: card, tiger: { suit: 'SPADES', rank: 'SEVEN' }, dragonRank: 7, tigerRank: 7, winner: 'TIE', suitedTie: false };

it('결과 형식을 검사한다', () => {
  expect(isDragonTigerRound(round)).toBe(true);
  expect(isDragonTigerRound({ ...round, dragonRank: 14 })).toBe(false);
  expect(isDragonTigerRound({ ...round, winner: 'PLAYER' })).toBe(false);
});

it('정산된 내 베팅만 자리별 결과로 바꾸고, 타이의 절반 반환은 HALF로 본다', () => {
  expect(betResults([
    { spot: 'DRAGON', stake: 1000, outcome: 'LOSE', payout: 500 },
    { spot: 'TIE', stake: 500, outcome: 'WIN', payout: 4500 },
    { spot: 'TIGER', stake: 100, outcome: 'LOSE', payout: 0 },
    { spot: 'SUITED_TIE', stake: 100, outcome: null, payout: null },
  ])).toEqual([
    { spot: 'DRAGON', stake: 1000, outcome: 'HALF', payout: 500 },
    { spot: 'TIE', stake: 500, outcome: 'WIN', payout: 4500 },
    { spot: 'TIGER', stake: 100, outcome: 'LOSE', payout: 0 },
  ]);
});

it('결과가 나온 뒤 지난 시간으로 드래곤 → 타이거 → 결과 순서로 보여 준다', () => {
  expect(revealState(0)).toEqual({ revealed: 0, done: false });
  expect(revealState(600)).toEqual({ revealed: 1, done: false });
  expect(revealState(1600)).toEqual({ revealed: 2, done: false });
  expect(revealState(2800)).toEqual({ revealed: 2, done: true });
  expect(revealState(null)).toEqual({ revealed: 2, done: true });
});

import { expect, it } from 'vitest';
import { shownScore } from './cards';

const cards = [{ suit: 'HEARTS', rank: 'SEVEN' }, { suit: 'CLUBS', rank: 'KING' }, { suit: 'SPADES', rank: 'SIX' }];

it('공개된 카드만 더해 끝자리를 점수로 낸다', () => {
  expect(shownScore(cards, 'player', new Set(['player-0']))).toBe(7);
  expect(shownScore(cards, 'player', new Set(['player-0', 'player-1']))).toBe(7);
  expect(shownScore(cards, 'player', new Set(['player-0', 'player-1', 'player-2']))).toBe(3);
});
it('공개된 카드가 없으면 점수를 보이지 않는다', () => {
  expect(shownScore(cards, 'player', new Set(['banker-0']))).toBeNull();
  expect(shownScore([], 'banker', new Set())).toBeNull();
});

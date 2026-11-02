import { expect, it } from 'vitest';
import { view } from './fixtures';
import { cardsTotal, dealerShownFrom } from './dealer';

const card = (rank: string) => ({ suit: 'CLUBS', rank });

it('A는 버스트하지 않을 때만 11로 센다', () => {
  expect(cardsTotal([card('ACE'), card('SIX')])).toBe(17);
  expect(cardsTotal([card('ACE'), card('SIX'), card('KING')])).toBe(17);
  expect(cardsTotal([card('ACE'), card('ACE'), card('NINE')])).toBe(21);
  expect(cardsTotal([card('QUEEN'), card('SIX'), card('NINE')])).toBe(25);
});

it('같은 판은 전에 보이던 카드 다음부터, 새 판은 업카드 다음부터 공개한다', () => {
  const settled = { ...view, phase: 'SETTLED' as const, holeHidden: false, dealerCards: [card('ACE'), card('FIVE'), card('TWO')] };
  expect(dealerShownFrom(view, settled)).toBe(1);
  expect(dealerShownFrom({ ...settled, version: 0 }, { ...settled, version: 1 })).toBe(3);
  expect(dealerShownFrom({ ...view, roundId: 3, dealerCards: settled.dealerCards }, settled)).toBe(1);
  expect(dealerShownFrom(null, settled)).toBe(1);
});

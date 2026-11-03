import { expect, it } from 'vitest';
import { isPicture, pipLayout, pipsIn, sideArea, topArea } from './pips';

const RANKS = ['ACE', 'TWO', 'THREE', 'FOUR', 'FIVE', 'SIX', 'SEVEN', 'EIGHT', 'NINE', 'TEN'];

it('숫자 카드는 숫자만큼 무늬가 있고 그림 카드는 무늬가 없다', () => {
  RANKS.forEach((rank, i) => expect(pipLayout(rank)).toHaveLength(i + 1));
  expect(pipLayout('KING')).toEqual([]);
  expect(isPicture('QUEEN')).toBe(true);
  expect(isPicture('TEN')).toBe(false);
});

it('세로로 살짝: 끝까지 끌면 맨 윗줄 무늬만, 덜 끌면 아직 안 보인다', () => {
  expect(RANKS.map((rank) => pipsIn(rank, topArea(1)))).toEqual([0, 1, 1, 2, 2, 2, 2, 2, 2, 2]);
  expect(pipsIn('NINE', topArea(0.4))).toBe(0);
});

it('가로로: 한쪽 세로줄 → 가운데 → 전체 순서로 보인다', () => {
  expect(RANKS.map((rank) => pipsIn(rank, sideArea(0.4)))).toEqual([0, 0, 0, 2, 2, 3, 3, 3, 4, 4]);
  expect(RANKS.map((rank) => pipsIn(rank, sideArea(0.6)))).toEqual([1, 2, 3, 2, 3, 3, 4, 5, 5, 6]);
  expect(RANKS.map((rank) => pipsIn(rank, sideArea(1)))).toEqual([1, 2, 3, 4, 5, 6, 7, 8, 9, 10]);
});

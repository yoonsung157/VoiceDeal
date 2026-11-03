import { expect, it } from 'vitest';
import { isPicture, pipLayout, visiblePips } from './pips';

const RANKS = ['ACE', 'TWO', 'THREE', 'FOUR', 'FIVE', 'SIX', 'SEVEN', 'EIGHT', 'NINE', 'TEN'];

it('숫자 카드는 숫자만큼 무늬가 있고 그림 카드는 무늬가 없다', () => {
  RANKS.forEach((rank, i) => expect(pipLayout(rank)).toHaveLength(i + 1));
  expect(pipLayout('KING')).toEqual([]);
  expect(isPicture('QUEEN')).toBe(true);
  expect(isPicture('TEN')).toBe(false);
});

it('1단계 세로로 살짝: 맨 윗줄 무늬만 보인다', () => {
  expect(RANKS.map((rank) => visiblePips(rank, 1))).toEqual([0, 1, 1, 2, 2, 2, 2, 2, 2, 2]);
});

it('2단계 가로로: 한쪽 세로줄까지 보여 4·5와 6·7·8과 9·10이 갈린다', () => {
  expect(RANKS.map((rank) => visiblePips(rank, 2))).toEqual([0, 1, 1, 3, 3, 4, 4, 4, 5, 5]);
});

it('3단계 더 올리기: 가운데 무늬까지 보여 6·7·8과 9·10이 갈린다', () => {
  expect(['SIX', 'SEVEN', 'EIGHT', 'NINE', 'TEN'].map((rank) => visiblePips(rank, 3))).toEqual([6, 7, 8, 9, 10]);
  expect(visiblePips('ACE', 3)).toBe(1);
});

it('0단계는 아무것도, 열면 모두 보인다', () => {
  expect(visiblePips('NINE', 0)).toBe(0);
  expect(visiblePips('NINE', 4)).toBe(9);
});

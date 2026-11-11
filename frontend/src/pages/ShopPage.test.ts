import { expect, it } from 'vitest';
import { activeSectionIndex, placeholderCounts } from './ShopPage';

const memory = (value: string | null) => ({ get: () => value, set: () => {}, remove: () => {} });
const DEFAULT = { CARD_BACK: 3, DEALER: 3, AVATAR: 3, NAME_FRAME: 3, TABLE_FELT: 3, NAME_COLOR: 3 };

it('상점 빈 칸 수는 분류마다 지난번 상품 수(1~12)를 쓰고, 처음이거나 이상한 값이면 3칸이다', () => {
  expect(placeholderCounts(memory(null))).toEqual(DEFAULT);
  expect(placeholderCounts(memory('{"CARD_BACK":5,"DEALER":0,"AVATAR":"2","NAME_FRAME":13}'))).toEqual({ ...DEFAULT, CARD_BACK: 5 });
  expect(placeholderCounts(memory('not json'))).toEqual(DEFAULT);
  expect(placeholderCounts(memory('null'))).toEqual(DEFAULT);
});

it('옆 분류 목록은 상단 막대 아래 선을 지난 마지막 분류를 켜고, 페이지 끝이면 마지막 분류를 켠다', () => {
  expect(activeSectionIndex([100, 600, 1200, 1800], 80, false)).toBe(0);
  expect(activeSectionIndex([-500, 60, 700, 1300], 80, false)).toBe(1);
  expect(activeSectionIndex([-1500, -900, -300, 81], 80, false)).toBe(3);
  expect(activeSectionIndex([-1500, -900, 50, 400], 80, true)).toBe(3);
  expect(activeSectionIndex([], 80, true)).toBe(0);
});

import { expect, it } from 'vitest';
import { placeholderCounts } from './ShopPage';

const memory = (value: string | null) => ({ get: () => value, set: () => {}, remove: () => {} });
const DEFAULT = { CARD_BACK: 3, DEALER: 3, AVATAR: 3, NAME_FRAME: 3 };

it('상점 빈 칸 수는 분류마다 지난번 상품 수(1~12)를 쓰고, 처음이거나 이상한 값이면 3칸이다', () => {
  expect(placeholderCounts(memory(null))).toEqual(DEFAULT);
  expect(placeholderCounts(memory('{"CARD_BACK":5,"DEALER":0,"AVATAR":"2","NAME_FRAME":13}'))).toEqual({ ...DEFAULT, CARD_BACK: 5 });
  expect(placeholderCounts(memory('not json'))).toEqual(DEFAULT);
  expect(placeholderCounts(memory('null'))).toEqual(DEFAULT);
});

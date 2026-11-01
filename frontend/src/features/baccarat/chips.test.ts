import { expect, it } from 'vitest';
import { chipLabel, chipStack } from './chips';

it('금액을 큰 칩부터 나눠 아래에서 위로 쌓는다', () => {
  expect(chipStack(1_700)).toEqual([1000, 500, 100, 100]);
  expect(chipStack(9_900)).toEqual([5000, 1000, 1000, 1000, 1000, 500, 100, 100, 100, 100]);
});
it('0칩은 빈 더미, 최대 10,000칩은 5,000칩 두 개다', () => {
  expect(chipStack(0)).toEqual([]);
  expect(chipStack(10_000)).toEqual([5000, 5000]);
});
it('1,000칩 이상은 K로 줄여 표시한다', () => {
  expect([100, 500, 1000, 5000].map(chipLabel)).toEqual(['100', '500', '1K', '5K']);
});

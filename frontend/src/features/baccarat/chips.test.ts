import { expect, it } from 'vitest';
import { BIG_CHIP_VALUES, chipLabel, chipStack } from './chips';

it('금액을 큰 칩부터 나눠 아래에서 위로 쌓는다', () => {
  expect(chipStack(1_700)).toEqual([1000, 500, 100, 100]);
  expect(chipStack(9_900)).toEqual([5000, 1000, 1000, 1000, 1000, 500, 100, 100, 100, 100]);
});
it('0칩은 빈 더미, 기본 칩도 큰 칩까지 써서 10,000칩은 10K 하나다', () => {
  expect(chipStack(0)).toEqual([]);
  expect(chipStack(10_000)).toEqual([10_000]);
});
it('바카라는 큰 칩(10K·50K·100K)까지 써서 쌓는다', () => {
  expect(chipStack(165_500, BIG_CHIP_VALUES)).toEqual([100_000, 50_000, 10_000, 5000, 500]);
  expect(chipStack(10_000, BIG_CHIP_VALUES)).toEqual([10_000]);
  expect([10_000, 50_000, 100_000].map(chipLabel)).toEqual(['10K', '50K', '100K']);
});
it('1,000칩 이상은 K로 줄여 표시한다', () => {
  expect([100, 500, 1000, 5000].map(chipLabel)).toEqual(['100', '500', '1K', '5K']);
});

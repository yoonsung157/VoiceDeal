import { expect, it } from 'vitest';
import { amountTokens, parseKoreanNumber } from './koreanNumber';

const amount = (text: string) => amountTokens(text).map(parseKoreanNumber);

it('단위 뒤의 "이요·이에요·이예요·입니다"는 말끝이라 2로 읽지 않는다', () => {
  // 2026-11-11 점검 ⑯: "오백이요"가 502, "천이에요"가 1002로 읽혀 걸 수 없는 금액이 되던 것.
  expect(amount('오백이요')).toEqual([500]);
  expect(amount('천이에요')).toEqual([1000]);
  expect(amount('삼천 이에요')).toEqual([3000]);
  expect(amount('만이예요')).toEqual([10000]);
  expect(amount('오천입니다')).toEqual([5000]);
});

it('단위 앞의 "이"나 말끝이 아닌 "이"는 그대로 숫자다', () => {
  expect(amount('이천')).toEqual([2000]);
  expect(amount('이백이')).toEqual([202]);
  expect(amount('천이백')).toEqual([1200]);
  expect(amount('삼촌')).toEqual([3000]);
});

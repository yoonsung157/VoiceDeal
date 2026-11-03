import { expect, it } from 'vitest';
import { betOutcome, betPlace, outcomeTone } from './betPlace';

it('베팅 코드를 게임마다 화면 말로 바꾼다', () => {
  expect(betPlace('BANKER')).toBe('뱅커');
  expect(betPlace('DT_SUITED_TIE')).toBe('같은 무늬 타이');
  expect(betPlace('RH_CAVE_2')).toBe('가운데 동굴');
  expect(betPlace('UTH_TRIPS')).toBe('트립스');
  expect(betPlace('SIC_BO_BIG')).toBe('대');
  expect(betPlace('SIC_BO_TOTAL_10')).toBe('합계 10');
  expect(betPlace('SIC_BO_PAIR_25')).toBe('2·5 조합');
  expect(betPlace('SIC_BO_TRIPLE_6')).toBe('트리플 6');
  expect(betPlace('UNKNOWN_CODE')).toBe('UNKNOWN_CODE');
  expect(betPlace(null)).toBe('—');
});

it('룰렛은 자리와 금액을 모두 보여 준다', () => {
  expect(betPlace('ROULETTE', 'RED:1000,17:500,DOZEN_2:200')).toBe('빨강 1,000 · 17번 500 · 13~24 200');
  expect(betPlace('ROULETTE', null)).toBe('ROULETTE');
});

it('결과는 이김·짐·비김·환불, 정산 전은 진행 중이다', () => {
  expect(betOutcome('WIN')).toBe('이김');
  expect(betOutcome('PUSH')).toBe('비김');
  expect(betOutcome(null)).toBe('진행 중');
});

it('결과마다 줄 색을 정한다', () => {
  expect(outcomeTone('WIN')).toBe('win');
  expect(outcomeTone('LOSE')).toBe('lose');
  expect(outcomeTone('PUSH')).toBe('push');
  expect(outcomeTone('VOID')).toBe('void');
  expect(outcomeTone(null)).toBe('open');
});

import { describe, expect, it } from 'vitest';
import { isStale, parseSpinCommand } from './voiceCommand';

describe('parseSpinCommand', () => {
  it.each([
    ['천 칩 스핀', 1000, true],
    ['오백 칩으로 돌려', 500, true],
    ['스핀', null, true],
    ['돌려 줘', null, true],
    ['레버 당겨', null, true],
    ['이천 칩', 2000, false],
    ['만 칩 걸고 시작', 10_000, true],
    ['1,500칩 spin', 1500, true],
    ['삼천', 3000, false],
  ])('%s', (text, stake, spin) => {
    expect(parseSpinCommand(text)).toEqual({ kind: 'spin', stake, spin });
  });

  it.each([
    ['스핀 취소', '부정·취소'],
    ['돌리지 마', '부정·취소'],
    ['천 말고 오백 스핀', '부정·취소'],
    ['오백 천 스핀', '금액이 여러 개'],
    ['오백천 스핀', '금액이 여러 개'],
    ['50칩 스핀', '걸 수 없어요'],
    ['2,050 스핀', '걸 수 없어요'],
    ['1,550 스핀', '걸 수 없어요'],
    ['안녕하세요', '알아듣지 못했어요'],
    ['', '알아듣지 못했어요'],
  ])('%s → 거부(%s)', (text, reason) => {
    const command = parseSpinCommand(text);
    expect(command.kind).toBe('reject');
    if (command.kind === 'reject') expect(command.reason).toContain(reason);
  });
});

it('스핀 번호나 금액 버전이 바뀌면 오래된 음성 결과로 본다', () => {
  expect(isStale({ roundNo: 2, version: 1 }, { roundNo: 2, version: 1 })).toBe(false);
  expect(isStale({ roundNo: 2, version: 1 }, { roundNo: 3, version: 1 })).toBe(true);
  expect(isStale({ roundNo: 2, version: 1 }, { roundNo: 2, version: 2 })).toBe(true);
});

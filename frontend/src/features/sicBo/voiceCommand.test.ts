import { describe, expect, it } from 'vitest';
import { isStale, parseSicBoCommand } from './voiceCommand';

describe('parseSicBoCommand', () => {
  it.each([
    ['대 천', 'BIG', 1000, false],
    ['빅에 오백', 'BIG', 500, false],
    ['소 이천 걸고 굴려', 'SMALL', 2000, true],
    ['홀', 'ODD', null, false],
    ['짝 백', 'EVEN', 100, false],
    ['합계 십 오백', 'TOTAL_10', 500, false],
    ['합계 십칠', 'TOTAL_17', null, false],
    ['합 4에 100', 'TOTAL_4', 100, false],
    ['삼 트리플 백', 'TRIPLE_3', 100, false],
    ['트리플 육 삼백', 'TRIPLE_6', 300, false],
    ['아무 트리플 천', 'ANY_TRIPLE', 1000, false],
    ['이 더블 이백', 'DOUBLE_2', 200, false],
    ['사 오 조합', 'PAIR_45', null, false],
    ['오사 조합 천', 'PAIR_45', 1000, false],
    ['조합 1 6 오백', 'PAIR_16', 500, false],
    ['숫자 육 천', 'SINGLE_6', 1000, false],
    ['굴려', null, null, true],
    ['주사위 던져', null, null, true],
  ])('%s', (text, spot, stake, roll) => {
    expect(parseSicBoCommand(text)).toEqual({ kind: 'bet', spot, stake, roll });
  });

  it.each([
    ['굴리기 취소', '부정·취소'],
    ['굴리지 마', '부정·취소'],
    ['대 말고 소', '부정·취소'],
    ['대 소 천', '한 자리만'],
    ['대 오백 천', '금액이 여러 개'],
    ['대 50', '걸 수 없어요'],
    ['대 2,050', '걸 수 없어요'],
    ['합계 삼', '4~17'],
    ['합계 십팔 백', '4~17'],
    ['삼 삼 조합', '더블로'],
    ['천 칩', '어느 자리'],
    ['안녕하세요', '알아듣지 못했어요'],
    ['', '알아듣지 못했어요'],
  ])('%s → 거부(%s)', (text, reason) => {
    const command = parseSicBoCommand(text);
    expect(command.kind).toBe('reject');
    if (command.kind === 'reject') expect(command.reason).toContain(reason);
  });
});

it('판 번호나 베팅 버전이 바뀌면 오래된 음성 결과로 본다', () => {
  expect(isStale({ roundNo: 2, version: 1 }, { roundNo: 2, version: 1 })).toBe(false);
  expect(isStale({ roundNo: 2, version: 1 }, { roundNo: 3, version: 1 })).toBe(true);
  expect(isStale({ roundNo: 2, version: 1 }, { roundNo: 2, version: 2 })).toBe(true);
});

import { describe, expect, it } from 'vitest';
import { isStale, parseDragonTigerCommand } from './voiceCommand';

describe('parseDragonTigerCommand', () => {
  it.each([
    ['드래곤 천', 'DRAGON', 1000, false],
    ['용에 오백', 'DRAGON', 500, false],
    ['타이거 이천 걸고 시작', 'TIGER', 2000, true],
    ['호랑이', 'TIGER', null, false],
    ['타이 백', 'TIE', 100, false],
    ['무승부 삼백', 'TIE', 300, false],
    ['같은 무늬 타이 백', 'SUITED_TIE', 100, false],
    ['수티드 타이 오백', 'SUITED_TIE', 500, false],
    ['시작', null, null, true],
    ['카드 뒤집어', null, null, true],
  ])('%s', (text, spot, stake, start) => {
    expect(parseDragonTigerCommand(text)).toEqual({ kind: 'bet', spot, stake, start });
  });

  it.each([
    ['시작 취소', '부정·취소'],
    ['드래곤 말고 타이거', '부정·취소'],
    ['드래곤 타이 천', '한 자리만'],
    ['타이거 오백 천', '금액이 여러 개'],
    ['드래곤 50', '걸 수 없어요'],
    ['타이 2,050', '걸 수 없어요'],
    ['천 칩', '어느 자리'],
    ['안녕하세요', '알아듣지 못했어요'],
    ['', '알아듣지 못했어요'],
  ])('%s → 거부(%s)', (text, reason) => {
    const command = parseDragonTigerCommand(text);
    expect(command.kind).toBe('reject');
    if (command.kind === 'reject') expect(command.reason).toContain(reason);
  });
});

it('판 번호나 베팅 버전이 바뀌면 오래된 음성 결과로 본다', () => {
  expect(isStale({ roundNo: 2, version: 1 }, { roundNo: 2, version: 1 })).toBe(false);
  expect(isStale({ roundNo: 2, version: 1 }, { roundNo: 3, version: 1 })).toBe(true);
  expect(isStale({ roundNo: 2, version: 1 }, { roundNo: 2, version: 2 })).toBe(true);
});

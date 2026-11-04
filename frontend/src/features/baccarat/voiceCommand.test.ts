import { describe, expect, it } from 'vitest';
import { parseKoreanNumber } from '../../shared/koreanNumber';
import { applyCommand, isStale, parseBetCommand } from './voiceCommand';

describe('parseKoreanNumber', () => {
  it.each([
    ['백', 100], ['오백', 500], ['천', 1000], ['천오백', 1500], ['삼천오백', 3500], ['만', 10_000], ['일만', 10_000],
    ['1000', 1000], ['2500', 2500], ['3천', 3000], ['1만', 10_000], ['만오천', 15_000], ['이십', 20],
  ])('%s → %d', (token, expected) => expect(parseKoreanNumber(token)).toBe(expected));
  it.each(['오백천', '오삼', '천천', '만만', '5백1000'])('%s → NaN(고쳐 말한 것일 수 있음)', (token) => {
    expect(parseKoreanNumber(token)).toBeNaN();
  });
});

describe('parseBetCommand', () => {
  it.each([
    ['플레이어에 100칩', 'PLAYER', 100, true],
    ['플레이어에 500', 'PLAYER', 500, true],
    ['뱅커에 500', 'BANKER', 500, true],
    ['타이에 천', 'TIE', 1000, true],
    ['플레이어 천오백 걸고 시작', 'PLAYER', 1500, true],
    ['뱅커에 500칩', 'BANKER', 500, true],
    ['타이에 천 칩', 'TIE', 1000, true],
    ['뱅커 오백', 'BANKER', 500, true],
    ['플레이어 1,000칩 걸고 시작', 'PLAYER', 1000, true],
    ['타이 이천', 'TIE', 2000, true],
    // 실제 마이크 시험에서 받아 적힌 그대로. 자리와 금액이 함께면 "시작" 없이도 바로 시작(2026-11-04).
    ['뱅커의 500', 'BANKER', 500, true],
    ['카이의 천', 'TIE', 1000, true],
    ['파이에 500', 'TIE', 500, true],
    ['뱅커의 삼촌', 'BANKER', 3000, true],
    ['플레이어 오촌', 'PLAYER', 5000, true],
    ['플레이어의 천 걸고 시작', 'PLAYER', 1000, true],
    ['타이의 이천', 'TIE', 2000, true],
    ['플레이어', 'PLAYER', null, false],
    ['삼천 칩', null, 3000, false],
    ['게임 시작', null, null, true],
    ['Banker 만', 'BANKER', 10_000, true],
    ['플레이어 2만', 'PLAYER', 20_000, true],
    ['뱅커 십만', 'BANKER', 100_000, true],
  ])('%s', (text, target, stake, start) => {
    expect(parseBetCommand(text)).toEqual({ kind: 'bet', target, stake, start });
  });

  it('대상 이름 속 글자(플레이어의 이, 타이의 이)를 금액으로 읽지 않는다', () => {
    expect(parseBetCommand('플레이어에 걸어')).toEqual({ kind: 'bet', target: 'PLAYER', stake: null, start: false });
    expect(parseBetCommand('타이')).toEqual({ kind: 'bet', target: 'TIE', stake: null, start: false });
  });

  it('베팅 취소는 선택을 비우는 명령이다', () => {
    expect(parseBetCommand('베팅 취소')).toEqual({ kind: 'clear' });
  });

  it.each([
    ['플레이어 말고 뱅커', '부정'],
    ['뱅커 아니고 타이', '부정'],
    ['시작하지 마', '부정'],
    ['플레이어랑 뱅커에 500', '대상이 여러 개'],
    ['뱅커에 500 아니 1000', '부정'],
    ['뱅커에 오백 천', '금액이 여러 개'],
    ['뱅커 취소하고 시작', '취소와 다른 명령'],
    ['뱅커에 50칩', '걸 수 없어요'],
    ['타이 1,550', '걸 수 없어요'],
    ['안녕하세요', '알아듣지 못했어요'],
    ['', '알아듣지 못했어요'],
  ])('%s → 거부(%s)', (text, reason) => {
    const command = parseBetCommand(text);
    expect(command.kind).toBe('reject');
    if (command.kind === 'reject') expect(command.reason).toContain(reason);
  });
});

describe('applyCommand', () => {
  it('말한 값만 바꾸고 금액은 더하지 않고 정한다', () => {
    const bet = { target: 'PLAYER' as const, stake: 3000 };
    expect(applyCommand(bet, { kind: 'bet', target: 'BANKER', stake: 500, start: false })).toEqual({ target: 'BANKER', stake: 500 });
    expect(applyCommand(bet, { kind: 'bet', target: null, stake: 1000, start: false })).toEqual({ target: 'PLAYER', stake: 1000 });
    expect(applyCommand(bet, { kind: 'bet', target: null, stake: null, start: true })).toEqual(bet);
    expect(applyCommand(bet, { kind: 'clear' })).toEqual({ target: null, stake: 0 });
    expect(applyCommand(bet, { kind: 'reject', reason: '' })).toEqual(bet);
  });
});

it('판 번호나 선택 버전이 바뀌면 오래된 음성 결과로 본다', () => {
  expect(isStale({ roundNo: 3, version: 5 }, { roundNo: 3, version: 5 })).toBe(false);
  expect(isStale({ roundNo: 3, version: 5 }, { roundNo: 4, version: 5 })).toBe(true);
  expect(isStale({ roundNo: 3, version: 5 }, { roundNo: 3, version: 6 })).toBe(true);
});

import { expect, it } from 'vitest';
import { isStale, parseVoiceCommand } from './voiceCommand';

it('카드 자리를 숫자·한자어·서수로 알아듣고 정렬한다', () => {
  expect(parseVoiceCommand('3번 1번 남겨')).toEqual({ kind: 'hold', held: [0, 2], draw: false });
  expect(parseVoiceCommand('일번 오번 홀드')).toEqual({ kind: 'hold', held: [0, 4], draw: false });
  expect(parseVoiceCommand('첫 번째랑 다섯째 남기고 바꿔')).toEqual({ kind: 'hold', held: [0, 4], draw: true });
  expect(parseVoiceCommand('2번 4번 남겨 줘. 바꿔')).toEqual({ kind: 'hold', held: [1, 3], draw: true });
});

it('전부 남기기·전부 바꾸기·지금 고른 대로 바꾸기·풀기를 구분한다', () => {
  expect(parseVoiceCommand('다 남겨')).toEqual({ kind: 'hold', held: [0, 1, 2, 3, 4], draw: false });
  expect(parseVoiceCommand('전부 남기고 바꿔')).toEqual({ kind: 'hold', held: [0, 1, 2, 3, 4], draw: true });
  expect(parseVoiceCommand('다 바꿔')).toEqual({ kind: 'hold', held: [], draw: true });
  expect(parseVoiceCommand('바꿔')).toEqual({ kind: 'hold', held: null, draw: true });
  expect(parseVoiceCommand('드로우')).toEqual({ kind: 'hold', held: null, draw: true });
  expect(parseVoiceCommand('다 풀어')).toEqual({ kind: 'hold', held: [], draw: false });
});

it('남기라는 말 없이 자리를 부르며 바꾸라고 하면 그 자리를 바꾼다', () => {
  expect(parseVoiceCommand('2번 바꿔')).toEqual({ kind: 'hold', held: [0, 2, 3, 4], draw: true });
  expect(parseVoiceCommand('1번 5번 버려')).toEqual({ kind: 'hold', held: [1, 2, 3], draw: true });
  expect(parseVoiceCommand('1번 남기고 나머지 버려')).toEqual({ kind: 'hold', held: [0], draw: true });
});

it('"이번엔"의 이번은 2번 카드로 읽지 않는다', () => {
  expect(parseVoiceCommand('이번엔 다 바꿔')).toEqual({ kind: 'hold', held: [], draw: true });
  expect(parseVoiceCommand('이번에는 1번 남기고 바꿔')).toEqual({ kind: 'hold', held: [0], draw: true });
  expect(parseVoiceCommand('이번 사번 남겨')).toEqual({ kind: 'hold', held: [1, 3], draw: false });
});

it('베팅·시작·취소는 블랙잭과 같은 방식으로 읽는다', () => {
  expect(parseVoiceCommand('천 칩 걸고 시작')).toEqual({ kind: 'bet', stake: 1000, start: true });
  expect(parseVoiceCommand('오백')).toEqual({ kind: 'bet', stake: 500, start: false });
  expect(parseVoiceCommand('딜')).toEqual({ kind: 'bet', stake: null, start: true });
  expect(parseVoiceCommand('베팅 취소')).toEqual({ kind: 'clear' });
});

it('헷갈리는 말은 실행하지 않는다', () => {
  for (const text of ['1번 말고 2번 남겨', '1번 1번 남겨', '1번 남기고 천 칩 시작', '남겨', '150칩 시작', '천 이천', '안녕']) {
    expect(parseVoiceCommand(text).kind).toBe('reject');
  }
});

it('말하는 동안 판·버전·금액이 바뀌면 오래된 결과다', () => {
  const ticket = { roundNo: 1, version: 0, stakeVersion: 2 };
  expect(isStale(ticket, { ...ticket })).toBe(false);
  expect(isStale(ticket, { ...ticket, version: 1 })).toBe(true);
  expect(isStale(ticket, { ...ticket, stakeVersion: 3 })).toBe(true);
});

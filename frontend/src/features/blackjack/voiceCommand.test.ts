import { expect, it } from 'vitest';
import { isStale, parseVoiceCommand } from './voiceCommand';

it.each([
  ['히트', 'HIT'], ['힛', 'HIT'], ['카드 한 장 더', 'HIT'], ['하나 더 줘', 'HIT'], ['Hit', 'HIT'],
  ['스탠드', 'STAND'], ['그만', 'STAND'], ['스톱!', 'STAND'], ['여기까지', 'STAND'],
  ['더블', 'DOUBLE'], ['더블 다운', 'DOUBLE'], ['두 배로', 'DOUBLE'],
  ['스플릿', 'SPLIT'], ['나눠 줘', 'SPLIT'],
  ['보험', 'INSURE'], ['보험 들어', 'INSURE'], ['보험 들게요', 'INSURE'], ['인슈어런스', 'INSURE'],
  ['보험 안 들어', 'DECLINE_INSURANCE'], ['보험 들지 마', 'DECLINE_INSURANCE'], ['보험 패스', 'DECLINE_INSURANCE'],
  ['보험 거절', 'DECLINE_INSURANCE'], ['보험은 안 할게', 'DECLINE_INSURANCE'],
])('"%s" → %s', (text, action) => expect(parseVoiceCommand(text)).toEqual({ kind: 'action', action }));

it.each([
  ['천 칩 걸고 시작', { kind: 'bet', stake: 1000, start: true }],
  ['오백', { kind: 'bet', stake: 500, start: false }],
  ['3천 칩', { kind: 'bet', stake: 3000, start: false }],
  ['시작', { kind: 'bet', stake: null, start: true }],
  ['베팅 취소', { kind: 'clear' }],
])('"%s" → 베팅', (text, command) => expect(parseVoiceCommand(text)).toEqual(command));

it.each([
  '히트 말고 스탠드', '더블 하지 마', '히트 아니', '히트 스탠드', '더블 스플릿', '보험 들고 히트',
  '천 칩 걸고 히트', '오백 천', '오십 칩', '천오십 칩', '취소하고 시작', '안녕하세요', '',
])('"%s"는 실행하지 않는다', (text) => expect(parseVoiceCommand(text).kind).toBe('reject'));

it('말하는 동안 판·판 버전·금액 선택 중 하나라도 바뀌면 오래된 결과다', () => {
  const t = { roundNo: 2, version: 1, stakeVersion: 0 };
  expect(isStale(t, { ...t })).toBe(false);
  expect(isStale(t, { ...t, roundNo: 3 })).toBe(true);
  expect(isStale(t, { ...t, version: 2 })).toBe(true);
  expect(isStale(t, { ...t, stakeVersion: 1 })).toBe(true);
});

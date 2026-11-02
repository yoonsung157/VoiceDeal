import { expect, it } from 'vitest';
import { hand, me, room } from './fixtures';
import { decideVoice, parseVoiceCommand, voiceTicket } from './voiceCommand';
import type { VoiceCommand } from './voiceCommand';

it.each([
  ['체크', 'CHECK'], ['첵', 'CHECK'], ['삥', 'BBING'], ['빙이요', 'BBING'], ['콜', 'CALL'], ['받을게', 'CALL'],
  ['따당', 'DDADANG'], ['따땅!', 'DDADANG'], ['쿼터', 'QUARTER'], ['하프', 'HALF'], ['하프 갈게요', 'HALF'],
  ['풀', 'FULL'], ['풀 베팅', 'FULL'], ['다이', 'DIE'], ['죽을게', 'DIE'], ['폴드', 'DIE'], ['접어요', 'DIE'],
])('"%s" → %s', (text, action) => expect(parseVoiceCommand(text)).toEqual({ kind: 'action', action }));

it.each([
  ['첫 번째 버리고 세 번째 공개', 0, 2],
  ['첫 번째 카드 버리고 세 번째 카드 오픈', 0, 2],
  ['4번 버리고 2번 공개', 3, 1],
  ['둘째 버려 넷째 보여 줘', 1, 3],
  ['버릴 카드는 세 번째, 공개는 첫 번째', 2, 0],
  ['두 번째 공개하고 네 번째 버릴게', 3, 1],
])('"%s" → 초이스', (text, discard, open) => expect(parseVoiceCommand(text)).toEqual({ kind: 'choice', discard, open }));

it.each([
  '콜 말고 다이', '다이 아니', '콜 하프', '체크 다이', '첫 번째 버리고 콜',
  '첫 번째 버리고', '세 번째 공개', '첫 번째 버리고 첫 번째 공개', '첫 번째 두 번째 버리고 세 번째 공개',
  '다이아', '안녕하세요', '',
])('"%s"는 실행하지 않는다', (text) => expect(parseVoiceCommand(text).kind).toBe('reject'));

const choosing = {
  ...room,
  hand: { ...hand, phase: 'CHOICE' as const, actorSeatNo: null, myActions: {},
    players: [{ ...me, chosen: false, upCards: [], downCount: 4, downCards: [...me.downCards, ...me.downCards] }, hand.players[1]] },
};
const half: VoiceCommand = { kind: 'action', action: 'HALF' };

it('내 차례에 허락된 행동만 보낸다', () => {
  expect(decideVoice(half, voiceTicket(room), room)).toMatchObject({ kind: 'play', action: 'HALF' });
  expect(decideVoice({ kind: 'action', action: 'CALL' }, voiceTicket(room), room).kind).toBe('reject');
  const notMine = { ...room, hand: { ...hand, actorSeatNo: 2 } };
  expect(decideVoice(half, voiceTicket(notMine), notMine).kind).toBe('reject');
});

it('말하는 동안 판 버전이 바뀌면 행동을 보내지 않는다', () => {
  const later = { ...room, hand: { ...hand, version: hand.version + 1 } };
  expect(decideVoice(half, voiceTicket(room), later).kind).toBe('reject');
  expect(decideVoice(half, null, room).kind).toBe('reject');
});

it('초이스는 같은 판의 초이스 단계에서 아직 안 골랐을 때만 보낸다', () => {
  const pick: VoiceCommand = { kind: 'choice', discard: 0, open: 2 };
  const othersChose = { ...choosing, hand: { ...choosing.hand, version: choosing.hand.version + 1 } };
  expect(decideVoice(pick, voiceTicket(choosing), othersChose)).toMatchObject({ kind: 'pick', discard: 0, open: 2 });
  expect(decideVoice(pick, voiceTicket(choosing), { ...choosing, hand: { ...choosing.hand, roundNo: 2 } }).kind).toBe('reject');
  expect(decideVoice(pick, voiceTicket(room), room).kind).toBe('reject');
  expect(decideVoice(half, voiceTicket(choosing), choosing).kind).toBe('reject');
});

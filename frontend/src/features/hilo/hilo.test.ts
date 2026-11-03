import { expect, it } from 'vitest';
import { hand as spHand, me as spMe, room as spRoom } from '../sevenPoker/fixtures';
import type { RoomView } from './api';
import { decideVoice, parseVoiceCommand, voiceTicket } from './voiceCommand';

it.each([
  ['하이', 'HIGH'], ['하이요', 'HIGH'], ['로우', 'LOW'], ['로우 할게요', 'LOW'], ['스윙', 'SWING'], ['스윙 갈게', 'SWING'],
])('"%s" → %s 선언', (text, declaration) => expect(parseVoiceCommand(text)).toEqual({ kind: 'declare', declaration }));

it.each(['하이 로우', '하이 콜', '로우 말고 다이'])('"%s"는 선언하지 않는다', (text) => expect(parseVoiceCommand(text).kind).toBe('reject'));

it('하프·다이는 선언으로 읽지 않는다', () => {
  expect(parseVoiceCommand('하프')).toEqual({ kind: 'action', action: 'HALF' });
  expect(parseVoiceCommand('다이')).toEqual({ kind: 'action', action: 'DIE' });
});

const meDeclaring = { ...spMe, lowName: '6 로우', declared: false, declaration: null };
const declaring = {
  ...spRoom,
  hand: { ...spHand, phase: 'DECLARE', actorSeatNo: null, myActions: {}, players: [meDeclaring, spHand.players[1]] },
} as unknown as RoomView;

it('선언 때만, 로우가 있어야 로우·스윙을 보낸다', () => {
  const ticket = voiceTicket(declaring);
  expect(decideVoice({ kind: 'declare', declaration: 'LOW' }, ticket, declaring)).toMatchObject({ kind: 'declare', declaration: 'LOW' });
  const noLow = { ...declaring, hand: { ...declaring.hand!, players: [{ ...meDeclaring, lowName: null }, spHand.players[1]] } } as RoomView;
  expect(decideVoice({ kind: 'declare', declaration: 'SWING' }, voiceTicket(noLow), noLow).kind).toBe('reject');
  expect(decideVoice({ kind: 'declare', declaration: 'HIGH' }, voiceTicket(noLow), noLow).kind).toBe('declare');
  const betting = spRoom as unknown as RoomView;
  expect(decideVoice({ kind: 'declare', declaration: 'HIGH' }, voiceTicket(betting), betting).kind).toBe('reject');
});

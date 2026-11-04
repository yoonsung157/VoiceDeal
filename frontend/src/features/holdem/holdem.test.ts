import { describe, expect, it } from 'vitest';
import { parseRoomId } from '../../app/routes';
import { isRoomView } from './api';
import type { Hand, Player, RoomView } from './api';
import { clampRaise, positionTags, raisePresets, revealAbove } from './flow';
import { decideVoice, parseHoldemCommand, voiceTicket } from './voiceCommand';

const c = (rank: string, suit = 'SPADES') => ({ suit, rank });
const me: Player = { seatNo: 1, userId: 10, stack: 9_950, streetBet: 50, contributed: 50, folded: false, allIn: false,
  holeCards: [c('ACE'), c('ACE', 'HEARTS')], handName: null, payout: null };
const other: Player = { ...me, seatNo: 2, userId: 20, stack: 9_900, streetBet: 100, contributed: 100, holeCards: [] };
const hand: Hand = {
  roundId: 3, roundNo: 1, version: 0, phase: 'BETTING', street: 0, buttonSeatNo: 1, smallBlindSeatNo: 1, bigBlindSeatNo: 2,
  actorSeatNo: 1, deadlineAt: '2026-11-03T00:00:20Z', pot: 150, currentBet: 100, board: [], players: [me, other],
  myActions: { FOLD: 0, CALL: 50, RAISE: 150, ALL_IN: 9_950 }, minRaiseTo: 200, maxRaiseTo: 10_000, showdown: false, pots: [],
};
const room: RoomView = {
  requestId: null, roomId: 9, name: '초보방', hostUserId: 10, mySeatNo: 1, nextHandAt: null, balance: 9_950, hand,
  seats: [{ seatNo: 1, userId: 10, nickname: '나', host: true, away: false, leaving: false },
    { seatNo: 2, userId: 20, nickname: '상대', host: false, away: false, leaving: false }],
};

it('방 상태 형식을 검사한다', () => {
  expect(isRoomView(room)).toBe(true);
  expect(isRoomView({ ...room, hand: { ...hand, board: [c('TWO'), c('THREE'), c('FOUR'), c('FIVE'), c('SIX'), c('SEVEN')] } })).toBe(false);
  expect(isRoomView({ ...room, hand: { ...hand, myActions: { DIE: 0 } } })).toBe(false);
  expect(isRoomView({ ...room, hand: { ...hand, pots: [{ amount: 200, fee: 10, winnerSeatNos: [1, 2], shares: [95, 95] }] } })).toBe(true);
  expect(isRoomView({ ...room, hand: { ...hand, pots: [{ amount: 200, fee: 10, winnerSeatNo: 1 }] } })).toBe(false);
});

it('레이즈 빠른 선택은 범위 안의 50칩 단위만, 입력값은 50칩 단위로 올린다', () => {
  // 콜 50 뒤 팟 200: ⅓ 팟 = 100 + 66 → 150(최소 미만이라 뺌), ½ 팟 = 200(최소와 같아 하나만), ⅔ 팟 = 233 → 200(같아 뺌), 팟 = 300, 2배 팟 = 500.
  expect(raisePresets(hand, me)).toEqual([{ label: '최소', to: 200 }, { label: '팟', to: 300 }, { label: '2배 팟', to: 500 }]);
  // 팟이 크면 비율마다 따로 나온다: 콜 50 뒤 팟 1,200 → ⅓ 500, ½ 700, ⅔ 900, 팟 1,300, 2배 2,500.
  expect(raisePresets({ ...hand, pot: 1_150 }, me).map((p) => [p.label, p.to])).toEqual([
    ['최소', 200], ['⅓ 팟', 500], ['½ 팟', 700], ['⅔ 팟', 900], ['팟', 1_300], ['2배 팟', 2_500]]);
  expect(clampRaise(hand, 120)).toBe(200);
  expect(clampRaise(hand, 260)).toBe(300);
  expect(clampRaise(hand, 10_000)).toBeNull();
  expect(raisePresets({ ...hand, minRaiseTo: null, maxRaiseTo: null }, me)).toEqual([]);
});

it('버튼·블라인드 표시와 홀덤 방 주소', () => {
  expect(positionTags(hand, 1)).toEqual(['D', 'SB']);
  expect(positionTags(hand, 2)).toEqual(['BB']);
  expect(parseRoomId('#/holdem/7', 'holdem')).toBe(7);
  expect(parseRoomId('#/holdem', 'holdem')).toBeNull();
  expect(parseRoomId('#/seven-poker/7', 'holdem')).toBeNull();
});

describe('parseHoldemCommand', () => {
  it.each([
    ['콜', { kind: 'action', action: 'CALL' }],
    ['체크', { kind: 'action', action: 'CHECK' }],
    ['폴드', { kind: 'action', action: 'FOLD' }],
    ['다이', { kind: 'action', action: 'FOLD' }],
    ['올인', { kind: 'action', action: 'ALL_IN' }],
    ['레이즈 오백', { kind: 'raise', to: 500, preset: null }],
    ['삼백 올려', { kind: 'raise', to: 300, preset: null }],
    ['하프', { kind: 'raise', to: null, preset: '½ 팟' }],
    ['팟', { kind: 'raise', to: null, preset: '팟' }],
    ['삼분의 일', { kind: 'raise', to: null, preset: '⅓ 팟' }],
    ['3분의 1 레이즈', { kind: 'raise', to: null, preset: '⅓ 팟' }],
    ['삼분의 이 올려', { kind: 'raise', to: null, preset: '⅔ 팟' }],
    ['더블 팟', { kind: 'raise', to: null, preset: '2배 팟' }],
    ['팟 두 배', { kind: 'raise', to: null, preset: '2배 팟' }],
    ['레이즈', { kind: 'raise', to: null, preset: null }],
  ])('%s', (text, expected) => expect(parseHoldemCommand(text)).toEqual(expected));

  it.each([['콜 말고 폴드', '부정'], ['콜하고 레이즈', '여러 개'], ['안녕', '알아듣지 못했어요']])('%s → 거부', (text, reason) => {
    const command = parseHoldemCommand(text);
    expect(command.kind).toBe('reject');
    if (command.kind === 'reject') expect(command.reason).toContain(reason);
  });
});

it('음성 결정은 내 차례·같은 판 버전·허락된 행동만 보낸다', () => {
  const ticket = voiceTicket(room);
  expect(decideVoice({ kind: 'action', action: 'CALL' }, ticket, room)).toMatchObject({ kind: 'play', action: 'CALL' });
  expect(decideVoice({ kind: 'action', action: 'CHECK' }, ticket, room).kind).toBe('reject');
  expect(decideVoice({ kind: 'raise', to: 500, preset: null }, ticket, room)).toMatchObject({ kind: 'play', action: 'RAISE', amount: 500 });
  expect(decideVoice({ kind: 'raise', to: 250, preset: null }, ticket, room)).toMatchObject({ kind: 'play', amount: 250 });
  expect(decideVoice({ kind: 'raise', to: 230, preset: null }, ticket, room).kind).toBe('reject');
  expect(decideVoice({ kind: 'raise', to: null, preset: '팟' }, ticket, room)).toMatchObject({ kind: 'play', amount: 300 });
  expect(decideVoice({ kind: 'raise', to: null, preset: null }, ticket, room)).toMatchObject({ kind: 'play', amount: 200 });
  expect(decideVoice({ kind: 'action', action: 'CALL' }, { roundNo: 1, version: 5 }, room).kind).toBe('reject');
  expect(decideVoice({ kind: 'action', action: 'CALL' }, ticket, { ...room, hand: { ...hand, actorSeatNo: 2 } }).kind).toBe('reject');
});

it('휴대폰 행동 칸이 내 카드를 가릴 때만 카드가 칸 위로 보이게 내릴 거리를 준다', () => {
  expect(revealAbove(702, 637)).toBe(81);
  expect(revealAbove(629.5, 637)).toBe(9);
  expect(revealAbove(600, 637)).toBe(0);
  expect(revealAbove(200, 637, 0)).toBe(0);
});

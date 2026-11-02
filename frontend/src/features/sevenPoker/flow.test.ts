import { expect, it } from 'vitest';
import { actionButtons, canStart, cardSlots, choiceReady, isNewer, rotateToMe, secondsLeft, streetLabel } from './flow';
import { hand, me, other, room } from './fixtures';

it('뒤로 가는 판·버전은 버리고 같은 버전의 좌석 변화는 받는다', () => {
  const older = { ...room, hand: { ...hand, version: 2 } };
  expect(isNewer(room, older)).toBe(false);
  expect(isNewer(room, { ...room, seats: room.seats.slice(0, 1) })).toBe(true);
  expect(isNewer(room, { ...room, hand: { ...hand, roundNo: 2, version: 1 } })).toBe(true);
  expect(isNewer({ ...room, hand: { ...hand, roundNo: 2 } }, room)).toBe(false);
  expect(isNewer(null, room)).toBe(true);
});

it('남은 시간은 올림한 초이고 지나면 0이다', () => {
  const at = Date.parse('2026-11-02T03:00:20Z');
  expect(secondsLeft('2026-11-02T03:00:20Z', at - 4_100)).toBe(5);
  expect(secondsLeft('2026-11-02T03:00:20Z', at + 1_000)).toBe(0);
  expect(secondsLeft(null, at)).toBeNull();
});

it('내 자리가 먼저 오게 돌린다', () => {
  const seats = [{ seatNo: 1 }, { seatNo: 2 }, { seatNo: 3 }, { seatNo: 4 }];
  expect(rotateToMe(seats, 3).map((s) => s.seatNo)).toEqual([3, 4, 1, 2]);
  expect(rotateToMe(seats, null).map((s) => s.seatNo)).toEqual([1, 2, 3, 4]);
});

it('카드는 숨은 2장 · 공개 · 마지막 숨은 카드 순서이고 남의 숨은 카드는 뒷면이다', () => {
  const seventh = { ...me, downCount: 3, downCards: [...me.downCards, { rank: 'TWO', suit: 'HEARTS' }] };
  expect(cardSlots(seventh).map((s) => s.kind === 'face' ? (s.hidden ? 'D' : 'U') : 'B').join('')).toBe('DDUUD');
  expect(cardSlots(other).map((s) => s.kind).join(',')).toBe('back,back,face,face');
});

it('행동 버튼은 서버가 허락한 것만 정해진 순서로 보인다', () => {
  expect(actionButtons(hand).map((b) => b.action)).toEqual(['CHECK', 'BBING', 'QUARTER', 'HALF', 'FULL', 'DIE']);
  expect(actionButtons({ ...hand, myActions: {} })).toEqual([]);
});

it('방장만, 판이 진행 중이 아니고 2명 이상일 때 시작할 수 있다', () => {
  expect(canStart(room, 10)).toBe(false);
  const settled = { ...room, hand: { ...hand, phase: 'SETTLED' as const } };
  expect(canStart(settled, 10)).toBe(true);
  expect(canStart(settled, 20)).toBe(false);
  expect(canStart({ ...room, hand: null, seats: room.seats.slice(0, 1) }, 10)).toBe(false);
});

it('초이스와 7구 이름', () => {
  expect(choiceReady(0, 1)).toBe(true);
  expect(choiceReady(2, 2)).toBe(false);
  expect(choiceReady(null, 1)).toBe(false);
  expect(streetLabel(4)).toBe('4구');
  expect(streetLabel(7)).toBe('히든(7구)');
});

import type { Card } from '../../shared/api/client';
import type { Action, Hand, Player, RoomView, Seat } from './api';

// 서버 SevenPokerRules와 같은 값(하이로우도 같은 규칙). 화면 표시에만 쓰고 최종 판단은 서버가 한다.
export const ANTE = 100;
export const MIN_BUY_IN = 1_000;
export const WARN_SECONDS = 5;

export const ACTION_LABELS: Record<Action, string> = {
  CHECK: '체크', BBING: '삥', CALL: '콜', DDADANG: '따당', QUARTER: '쿼터', HALF: '하프', FULL: '풀', DIE: '다이',
};

export const streetLabel = (street: number) => street >= 7 ? '히든(7구)' : `${street}구`;

/**
 * next가 지금 보여 주는 방 상태를 덮어써도 되는지. 판 번호나 같은 판의 버전이 뒤로 가는 응답은 버린다.
 * 판이 같고 버전도 같으면 좌석만 바뀌었을 수 있으므로 받아들인다.
 */
export function isNewer(current: RoomView | null, next: RoomView): boolean {
  if (!current || current.roomId !== next.roomId || !current.hand || !next.hand) return true;
  if (next.hand.roundNo !== current.hand.roundNo) return next.hand.roundNo > current.hand.roundNo;
  return next.hand.version >= current.hand.version;
}

/** 남은 초(올림). 마감이 없으면 null, 지났으면 0. */
export function secondsLeft(deadlineAt: string | null, now: number): number | null {
  if (!deadlineAt) return null;
  const at = Date.parse(deadlineAt);
  if (Number.isNaN(at)) return null;
  return Math.max(0, Math.ceil((at - now) / 1000));
}

/** 내 자리가 먼저 오게 좌석 번호 순서를 돌린다. 앉아 있지 않으면 번호 순서 그대로다. */
export function rotateToMe<T extends { seatNo: number }>(items: T[], mySeatNo: number | null): T[] {
  const sorted = [...items].sort((a, b) => a.seatNo - b.seatNo);
  const index = mySeatNo === null ? -1 : sorted.findIndex((item) => item.seatNo >= mySeatNo);
  return index <= 0 ? sorted : [...sorted.slice(index), ...sorted.slice(0, index)];
}

export type CardSlot = { kind: 'face'; card: Card; hidden: boolean } | { kind: 'back' };

/**
 * 한 사람의 카드를 실제 놓인 순서로 펼친다: 숨은 카드 2장, 공개 카드, 마지막(7구) 숨은 카드.
 * 남의 숨은 카드는 서버가 보내지 않으므로 뒷면으로 그린다.
 */
export function cardSlots(player: Player): CardSlot[] {
  const down: CardSlot[] = player.downCards.length === player.downCount
    ? player.downCards.map((card) => ({ kind: 'face', card, hidden: true }))
    : Array.from({ length: player.downCount }, () => ({ kind: 'back' }));
  const up: CardSlot[] = player.upCards.map((card) => ({ kind: 'face', card, hidden: false }));
  return [...down.slice(0, 2), ...up, ...down.slice(2)];
}

export const seatName = (seats: Seat[], seatNo: number) =>
  seats.find((seat) => seat.seatNo === seatNo)?.nickname ?? `${seatNo}번 자리(나감)`;

export const myPlayer = (room: RoomView): Player | null =>
  room.hand?.players.find((player) => player.seatNo === room.mySeatNo) ?? null;

/** 방장이 첫 판(또는 기다리는 다음 판)을 바로 시작할 수 있는지. 최종 판단은 서버가 한다. */
export function canStart(room: RoomView, userId: number): boolean {
  const running = room.hand !== null && room.hand.phase !== 'SETTLED';
  return room.hostUserId === userId && !running && room.seats.length >= 2;
}

/** 내 행동 버튼에 보일 순서. 서버가 허락한 행동만 남긴다. */
export function actionButtons(hand: Hand): { action: Action; amount: number }[] {
  return (Object.keys(ACTION_LABELS) as Action[])
    .filter((action) => hand.myActions[action] !== undefined)
    .map((action) => ({ action, amount: hand.myActions[action] ?? 0 }));
}

/** 초이스: 처음 받은 4장 중 버릴 카드와 공개할 카드는 서로 달라야 한다. */
export const choiceReady = (discard: number | null, open: number | null) =>
  discard !== null && open !== null && discard !== open;

export const DECLARE_LABELS: Record<'HIGH' | 'LOW' | 'SWING', string> = { HIGH: '하이', LOW: '로우', SWING: '스윙' };
export const SIDE_LABELS: Record<'HIGH' | 'LOW' | 'ALL', string> = { HIGH: '하이', LOW: '로우', ALL: '전부' };
export const DECLARE_SECONDS = 15;

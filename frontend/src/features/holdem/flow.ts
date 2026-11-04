import type { Hand, Player, RoomView } from './api';
import type { Action } from './api';

// 서버 HoldemRules와 같은 값. 화면 표시에만 쓰고 최종 판단은 서버가 한다.
export const SMALL_BLIND = 50;
export const BIG_BLIND = 100;
export const UNIT = 50;
export const MAX_SEATS = 6;
export const MIN_BUY_IN = 2_000;
export const BET_SECONDS = 20;
export { WARN_SECONDS, rotateToMe, seatName, secondsLeft } from '../sevenPoker/flow';

export const ACTION_LABELS: Record<Action, string> = { FOLD: '폴드', CHECK: '체크', CALL: '콜', RAISE: '레이즈', ALL_IN: '올인' };
export const STREET_LABELS = ['프리플롭', '플롭', '턴', '리버'];

/**
 * next가 지금 보여 주는 방 상태를 덮어써도 되는지. 판 번호나 같은 판의 버전이 뒤로 가는 응답은 버린다.
 * 판이 같고 버전도 같으면 좌석만 바뀌었을 수 있으므로 받아들인다.
 */
export function isNewer(current: RoomView | null, next: RoomView): boolean {
  if (!current || current.roomId !== next.roomId || !current.hand || !next.hand) return true;
  if (next.hand.roundNo !== current.hand.roundNo) return next.hand.roundNo > current.hand.roundNo;
  return next.hand.version >= current.hand.version;
}

export const myPlayer = (room: RoomView): Player | null =>
  room.hand?.players.find((player) => player.seatNo === room.mySeatNo) ?? null;

/** 방장이 첫 판(또는 기다리는 다음 판)을 바로 시작할 수 있는지. 최종 판단은 서버가 한다. */
export function canStart(room: RoomView, userId: number): boolean {
  const running = room.hand !== null && room.hand.phase !== 'SETTLED';
  return room.hostUserId === userId && !running && room.seats.length >= 2;
}

const floorUnit = (n: number) => Math.floor(n / UNIT) * UNIT;

/** 팟 비율 레이즈 이름과 비율. 콜한 뒤의 팟에 이 비율만큼 더 얹는다(작게 ⅓, 보통 ½·⅔, 크게 팟·2배 — 2026-11-03 사용자 결정으로 셋만 더함). */
export const POT_FRACTIONS = [['⅓ 팟', 1 / 3], ['½ 팟', 1 / 2], ['⅔ 팟', 2 / 3], ['팟', 1], ['2배 팟', 2]] as const;
export type PotPreset = typeof POT_FRACTIONS[number][0];

/**
 * 레이즈 빠른 선택(이번 라운드 총액). 최소와 팟 비율들(콜한 뒤 팟 × 비율을 더 얹음, 50칩 단위 내림). 범위를 벗어나면 빼고, 같은 값은 앞의 것 하나만 둔다.
 * 남은 칩 전부는 올인 버튼으로 낸다.
 */
export function raisePresets(hand: Hand, me: Player): { label: string; to: number }[] {
  if (hand.minRaiseTo === null || hand.maxRaiseTo === null) return [];
  const toCall = hand.currentBet - me.streetBet;
  const potAfterCall = hand.pot + toCall;
  const candidates = [
    { label: '최소', to: hand.minRaiseTo },
    ...POT_FRACTIONS.map(([label, ratio]) => ({ label, to: floorUnit(hand.currentBet + potAfterCall * ratio) })),
  ];
  const seen = new Set<number>();
  return candidates.filter(({ to }) => {
    if (to < hand.minRaiseTo! || to >= hand.maxRaiseTo! || seen.has(to)) return false;
    seen.add(to);
    return true;
  });
}

/** 레이즈 입력값을 범위 안의 50칩 단위로 맞춘다. 남은 칩 전부 이상이면 null(올인으로 내야 함). */
export function clampRaise(hand: Hand, to: number): number | null {
  if (hand.minRaiseTo === null || hand.maxRaiseTo === null) return null;
  const value = Math.max(hand.minRaiseTo, Math.ceil(to / UNIT) * UNIT);
  return value >= hand.maxRaiseTo ? null : value;
}

/** 좌석 표시: 버튼·블라인드. */
export function positionTags(hand: Hand, seatNo: number): string[] {
  const tags: string[] = [];
  if (hand.buttonSeatNo === seatNo) tags.push('D');
  if (hand.smallBlindSeatNo === seatNo) tags.push('SB');
  if (hand.bigBlindSeatNo === seatNo) tags.push('BB');
  return tags;
}

/** 휴대폰에서 아래에 붙은 행동 칸이 내 카드를 가리면 카드가 칸 위로 gap만큼 떨어져 보이도록 내릴 거리(픽셀). 안 가리면 0. */
export function revealAbove(cardsBottom: number, barTop: number, gap = 16): number {
  return cardsBottom > barTop - gap ? Math.ceil(cardsBottom - barTop + gap) : 0;
}

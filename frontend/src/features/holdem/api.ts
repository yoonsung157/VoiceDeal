// 텍사스 홀덤 API 클라이언트(docs/개발가이드.md "홀덤 API"). 공통 호출·오류 구분은 shared/api/client에 있다.
// 방 목록 응답과 좌석 형식은 세븐 포커와 같다.
import { call, isCard, isNumber, isObject, json } from '../../shared/api/client';
import type { Card } from '../../shared/api/client';
import { isRoomList } from '../sevenPoker/api';
import type { RoomList, Seat } from '../sevenPoker/api';

export type { RoomList, RoomSummary, Seat } from '../sevenPoker/api';
export type Phase = 'BETTING' | 'SETTLED';
export type Action = 'FOLD' | 'CHECK' | 'CALL' | 'RAISE' | 'ALL_IN';
export const ACTIONS: Action[] = ['FOLD', 'CHECK', 'CALL', 'RAISE', 'ALL_IN'];

/** holeCards는 보는 사람에게 보이는 카드만 온다(본인, 쇼다운의 남은 사람). payout은 정산 뒤에만 있다. */
export interface Player {
  seatNo: number; userId: number; stack: number; streetBet: number; contributed: number; folded: boolean; allIn: boolean;
  holeCards: Card[]; handName: string | null; payout: number | null;
}
/** 무승부면 winnerSeatNos가 여럿이고 shares가 같은 순서로 받은 칩이다. */
export interface Pot { amount: number; fee: number; winnerSeatNos: number[]; shares: number[] }
/**
 * myActions는 내 차례일 때 할 수 있는 행동과 실제로 낼 칩(레이즈는 가장 작은 레이즈)이다.
 * minRaiseTo·maxRaiseTo는 레이즈할 수 있을 때 이번 라운드에 놓을 총액 범위다. street는 0 프리플롭 ~ 3 리버.
 */
export interface Hand {
  roundId: number; roundNo: number; version: number; phase: Phase; street: number;
  buttonSeatNo: number; smallBlindSeatNo: number; bigBlindSeatNo: number; actorSeatNo: number | null;
  deadlineAt: string | null; pot: number; currentBet: number; board: Card[]; players: Player[];
  myActions: Partial<Record<Action, number>>; minRaiseTo: number | null; maxRaiseTo: number | null;
  showdown: boolean; pots: Pot[];
}
export interface RoomView {
  requestId: string | null; roomId: number; name: string; hostUserId: number; mySeatNo: number | null;
  seats: Seat[]; nextHandAt: string | null; hand: Hand | null; balance: number;
}

const isString = (v: unknown): v is string => typeof v === 'string';
const isBool = (v: unknown): v is boolean => typeof v === 'boolean';
const isNullable = <T>(v: unknown, check: (x: unknown) => x is T) => v === null || check(v);
const isCards = (v: unknown, max: number) => Array.isArray(v) && v.length <= max && v.every(isCard);
const isNumbers = (v: unknown) => Array.isArray(v) && v.every(isNumber);

const isSeat = (v: unknown): v is Seat => isObject(v) && isNumber(v.seatNo) && isNumber(v.userId)
  && isString(v.nickname) && isBool(v.host) && isBool(v.away) && isBool(v.leaving);

const isPlayer = (v: unknown): v is Player => isObject(v) && isNumber(v.seatNo) && isNumber(v.userId)
  && isNumber(v.stack) && isNumber(v.streetBet) && isNumber(v.contributed) && isBool(v.folded) && isBool(v.allIn)
  && isCards(v.holeCards, 2) && isNullable(v.handName, isString) && isNullable(v.payout, isNumber);

const isPot = (v: unknown): v is Pot => isObject(v) && isNumber(v.amount) && isNumber(v.fee)
  && isNumbers(v.winnerSeatNos) && isNumbers(v.shares);

const isActions = (v: unknown) => isObject(v)
  && Object.entries(v).every(([key, amount]) => ACTIONS.includes(key as Action) && isNumber(amount));

export const isHand = (v: unknown): v is Hand => isObject(v) && isNumber(v.roundId) && isNumber(v.roundNo)
  && isNumber(v.version) && (v.phase === 'BETTING' || v.phase === 'SETTLED') && isNumber(v.street)
  && isNumber(v.buttonSeatNo) && isNumber(v.smallBlindSeatNo) && isNumber(v.bigBlindSeatNo)
  && isNullable(v.actorSeatNo, isNumber) && isNullable(v.deadlineAt, isString) && isNumber(v.pot)
  && isNumber(v.currentBet) && isCards(v.board, 5) && Array.isArray(v.players) && v.players.every(isPlayer)
  && isActions(v.myActions) && isNullable(v.minRaiseTo, isNumber) && isNullable(v.maxRaiseTo, isNumber)
  && isBool(v.showdown) && Array.isArray(v.pots) && v.pots.every(isPot);

export const isRoomView = (v: unknown): v is RoomView => isObject(v) && isNullable(v.requestId, isString)
  && isNumber(v.roomId) && isString(v.name) && isNumber(v.hostUserId) && isNullable(v.mySeatNo, isNumber)
  && Array.isArray(v.seats) && v.seats.every(isSeat) && isNullable(v.nextHandAt, isString)
  && isNullable(v.hand, isHand) && isNumber(v.balance);

export const getRooms = (signal?: AbortSignal) => call('/api/holdem/rooms', { signal }, (v): v is RoomList => isRoomList(v));

export const getRoom = (roomId: number, signal?: AbortSignal) => call(`/api/holdem/rooms/${roomId}`, { signal }, isRoomView);

export const createRoom = (request: { requestId: string; name: string }, signal?: AbortSignal) =>
  call('/api/holdem/rooms', json('POST', request, signal), isRoomView);

export type RoomCommand = 'join' | 'leave' | 'start';
export const roomCommand = (roomId: number, command: RoomCommand, requestId: string, signal?: AbortSignal) =>
  call(`/api/holdem/rooms/${roomId}/${command}`, json('POST', { requestId }, signal), isRoomView);

/** amount는 RAISE일 때 이번 라운드에 놓을 총액이다. */
export const act = (roundId: number, request: { requestId: string; action: Action; amount?: number; expectedVersion: number },
  signal?: AbortSignal) => call(`/api/holdem/rounds/${roundId}/actions`, json('POST', request, signal), isRoomView);

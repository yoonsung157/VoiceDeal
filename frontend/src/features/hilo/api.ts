// 하이로우 API 클라이언트(docs/개발가이드.md "하이로우 API"). 방·베팅 형식은 세븐 포커와 같고 선언·하이/로우 몫이 더해졌다. 공통 호출·오류 구분은 shared/api/client에 있다.
import { call, isCard, isNumber, isObject, json } from '../../shared/api/client';
import type { Card } from '../../shared/api/client';

export type Phase = 'CHOICE' | 'BETTING' | 'DECLARE' | 'SETTLED';
export type Declaration = 'HIGH' | 'LOW' | 'SWING';
const DECLARATIONS = ['HIGH', 'LOW', 'SWING'];
export type Action = 'CHECK' | 'BBING' | 'CALL' | 'DDADANG' | 'QUARTER' | 'HALF' | 'FULL' | 'DIE';
export const ACTIONS: Action[] = ['CHECK', 'BBING', 'CALL', 'DDADANG', 'QUARTER', 'HALF', 'FULL', 'DIE'];

export interface RoomSummary { id: number; name: string; players: number; inHand: boolean }
/** myRoomId는 지금 앉아 있는 방(없으면 null). */
export interface RoomList { myRoomId: number | null; rooms: RoomSummary[] }
/** avatar·nameFrame·nameColor는 그 회원이 착용한 상점 캐릭터·닉네임 테두리 ID(옛 서버 응답에는 없음). */
export interface Seat { seatNo: number; userId: number; nickname: string; host: boolean; away: boolean; leaving: boolean; avatar?: string; nameFrame?: string; nameColor?: string }
/** downCards는 보는 사람에게 보이는 숨은 카드만 온다(본인, 끝까지 간 판의 남은 사람). payout은 정산 뒤에만 있다. */
export interface Player {
  seatNo: number; userId: number; stack: number; streetBet: number; contributed: number; folded: boolean;
  upCards: Card[]; downCount: number; downCards: Card[]; chosen: boolean; handName: string | null; lowName: string | null;
  openHandName: string | null; declared: boolean; declaration: Declaration | null; payout: number | null;
}
/** 한 팟의 몫. side는 HIGH·LOW·ALL이다(혼자 남음·한쪽만 있음·스윙 성공은 ALL). */
export interface Share { seatNo: number; side: 'HIGH' | 'LOW' | 'ALL'; amount: number }
export interface Pot { amount: number; fee: number; shares: Share[] }
/** myActions는 내 차례일 때 할 수 있는 행동과 실제로 낼 칩이다. deadlineAt은 서버 시각(ISO)이다. */
export interface Hand {
  roundId: number; roundNo: number; version: number; phase: Phase; street: number; actorSeatNo: number | null;
  deadlineAt: string | null; pot: number; currentBet: number; raises: number; players: Player[];
  myActions: Partial<Record<Action, number>>; showdown: boolean; pots: Pot[];
}
/** hand는 가장 최근 판(진행 중이거나 막 끝난 판). 조회로 받은 상태는 requestId가 null이다. */
export interface RoomView {
  requestId: string | null; roomId: number; name: string; hostUserId: number; mySeatNo: number | null;
  seats: Seat[]; nextHandAt: string | null; hand: Hand | null; balance: number;
}

const PHASES = ['CHOICE', 'BETTING', 'DECLARE', 'SETTLED'];
const isString = (v: unknown): v is string => typeof v === 'string';
const isNullable = <T>(v: unknown, check: (x: unknown) => x is T) => v === null || check(v);
const isCards = (v: unknown) => Array.isArray(v) && v.every(isCard);
const isBool = (v: unknown): v is boolean => typeof v === 'boolean';

const isSummary = (v: unknown): v is RoomSummary => isObject(v) && isNumber(v.id) && isString(v.name)
  && isNumber(v.players) && isBool(v.inHand);

export const isRoomList = (v: unknown): v is RoomList => isObject(v) && isNullable(v.myRoomId, isNumber)
  && Array.isArray(v.rooms) && v.rooms.every(isSummary);

const isSeat = (v: unknown): v is Seat => isObject(v) && isNumber(v.seatNo) && isNumber(v.userId)
  && isString(v.nickname) && isBool(v.host) && isBool(v.away) && isBool(v.leaving) && (v.avatar === undefined || isString(v.avatar)) && (v.nameFrame === undefined || isString(v.nameFrame)) && (v.nameColor === undefined || isString(v.nameColor));

const isPlayer = (v: unknown): v is Player => isObject(v) && isNumber(v.seatNo) && isNumber(v.userId)
  && isNumber(v.stack) && isNumber(v.streetBet) && isNumber(v.contributed) && isBool(v.folded)
  && isCards(v.upCards) && isNumber(v.downCount) && isCards(v.downCards) && isBool(v.chosen)
  && isNullable(v.handName, isString) && isNullable(v.lowName, isString) && isNullable(v.openHandName, isString)
  && isBool(v.declared) && (v.declaration === null || DECLARATIONS.includes(v.declaration as string)) && isNullable(v.payout, isNumber);

const isShare = (v: unknown): v is Share => isObject(v) && isNumber(v.seatNo) && ['HIGH', 'LOW', 'ALL'].includes(v.side as string)
  && isNumber(v.amount);
const isPot = (v: unknown): v is Pot => isObject(v) && isNumber(v.amount) && isNumber(v.fee)
  && Array.isArray(v.shares) && v.shares.every(isShare);

const isActions = (v: unknown) => isObject(v)
  && Object.entries(v).every(([key, amount]) => ACTIONS.includes(key as Action) && isNumber(amount));

export const isHand = (v: unknown): v is Hand => isObject(v) && isNumber(v.roundId) && isNumber(v.roundNo)
  && isNumber(v.version) && PHASES.includes(v.phase as string) && isNumber(v.street)
  && isNullable(v.actorSeatNo, isNumber) && isNullable(v.deadlineAt, isString) && isNumber(v.pot)
  && isNumber(v.currentBet) && isNumber(v.raises) && Array.isArray(v.players) && v.players.every(isPlayer)
  && isActions(v.myActions) && isBool(v.showdown) && Array.isArray(v.pots) && v.pots.every(isPot);

export const isRoomView = (v: unknown): v is RoomView => isObject(v) && isNullable(v.requestId, isString)
  && isNumber(v.roomId) && isString(v.name) && isNumber(v.hostUserId) && isNullable(v.mySeatNo, isNumber)
  && Array.isArray(v.seats) && v.seats.every(isSeat) && isNullable(v.nextHandAt, isString)
  && isNullable(v.hand, isHand) && isNumber(v.balance);

export const getRooms = (signal?: AbortSignal) => call('/api/hilo/rooms', { signal }, isRoomList);

export const getRoom = (roomId: number, signal?: AbortSignal) =>
  call(`/api/hilo/rooms/${roomId}`, { signal }, isRoomView);

export const createRoom = (request: { requestId: string; name: string }, signal?: AbortSignal) =>
  call('/api/hilo/rooms', json('POST', request, signal), isRoomView);

export type RoomCommand = 'join' | 'leave' | 'start';
export const roomCommand = (roomId: number, command: RoomCommand, requestId: string, signal?: AbortSignal) =>
  call(`/api/hilo/rooms/${roomId}/${command}`, json('POST', { requestId }, signal), isRoomView);

export const choose = (roundId: number, request: { requestId: string; discard: number; open: number }, signal?: AbortSignal) =>
  call(`/api/hilo/rounds/${roundId}/choice`, json('POST', request, signal), isRoomView);

export const act = (roundId: number, request: { requestId: string; action: Action; expectedVersion: number }, signal?: AbortSignal) =>
  call(`/api/hilo/rounds/${roundId}/actions`, json('POST', request, signal), isRoomView);

export const declare = (roundId: number, request: { requestId: string; declaration: Declaration }, signal?: AbortSignal) =>
  call(`/api/hilo/rounds/${roundId}/declare`, json('POST', request, signal), isRoomView);

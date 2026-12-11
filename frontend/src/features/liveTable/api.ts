// 바카라·드래곤 타이거 공유 테이블 API(docs/개발가이드.md "공유 테이블 API"). 서버가 판을 계속 진행하고, 화면은 상태를 읽어 따라간다.
import { call, isNumber, isObject, json } from '../../shared/api/client';

export type LiveGame = 'baccarat' | 'dragon-tiger';
export type LivePhase = 'IDLE' | 'BETTING' | 'CLOSING' | 'SHOWING';
export interface SpotTotal { spot: string; amount: number; players: number }
/** 내 베팅. outcome·payout은 정산 뒤에만 있다. */
export interface MyBet { spot: string; stake: number; outcome: 'WIN' | 'LOSE' | 'PUSH' | null; payout: number | null }
/**
 * 테이블 상태. phaseEndsAt은 베팅 마감(BETTING)이나 다음 판 시각(SHOWING), settledAt은 결과가 나온 시각(공개 연출의 시작)이다.
 * road는 이 슈의 승자 기록이며 결과를 보여 주는 중에는 이번 판을 빼고 온다.
 */
export interface TableView<R> {
  game: string; phase: LivePhase; roundId: number | null; roundNo: number | null;
  phaseEndsAt: string | null; settledAt: string | null; serverNow: string; bettingSeconds: number;
  shoeNo: number; newShoe: boolean; cardsLeft: number; watchers: number;
  totals: SpotTotal[]; myBets: MyBet[]; result: R | null; balance: number; road: string[];
}
export interface PlaceResponse { requestId: string; roundId: number; bets: { spot: string; stake: number }[]; balanceAfter: number }

const PHASES = ['IDLE', 'BETTING', 'CLOSING', 'SHOWING'];
const isTime = (v: unknown) => v === null || (typeof v === 'string' && !Number.isNaN(Date.parse(v)));
const isTotal = (v: unknown): v is SpotTotal => isObject(v) && typeof v.spot === 'string' && isNumber(v.amount) && isNumber(v.players);
const isMyBet = (v: unknown): v is MyBet => isObject(v) && typeof v.spot === 'string' && isNumber(v.stake)
  && (v.outcome === null || v.outcome === 'WIN' || v.outcome === 'LOSE' || v.outcome === 'PUSH')
  && (v.payout === null || isNumber(v.payout));

export function isTableView<R>(v: unknown, isResult: (r: unknown) => r is R): v is TableView<R> {
  return isObject(v) && typeof v.game === 'string' && PHASES.includes(v.phase as string)
    && (v.roundId === null || isNumber(v.roundId)) && (v.roundNo === null || isNumber(v.roundNo))
    && isTime(v.phaseEndsAt) && isTime(v.settledAt) && typeof v.serverNow === 'string' && isTime(v.serverNow)
    && isNumber(v.bettingSeconds) && isNumber(v.shoeNo) && typeof v.newShoe === 'boolean' && isNumber(v.cardsLeft)
    && isNumber(v.watchers) && Array.isArray(v.totals) && v.totals.every(isTotal)
    && Array.isArray(v.myBets) && v.myBets.every(isMyBet) && (v.result === null || isResult(v.result))
    && isNumber(v.balance) && Array.isArray(v.road) && v.road.every((w) => typeof w === 'string');
}

const isPlaceResponse = (v: unknown): v is PlaceResponse => isObject(v) && typeof v.requestId === 'string'
  && isNumber(v.roundId) && Array.isArray(v.bets) && isNumber(v.balanceAfter);

export const getTable = <R>(game: LiveGame, isResult: (r: unknown) => r is R, signal?: AbortSignal) =>
  call(`/api/${game}/table`, { signal }, (b): b is TableView<R> => isTableView(b, isResult));

export const placeBets = (game: LiveGame, request: { requestId: string; roundId: number; bets: { spot: string; stake: number }[] }) =>
  call(`/api/${game}/table/bets`, json('POST', request), isPlaceResponse);

export const cancelBets = (game: LiveGame, request: { requestId: string; roundId: number }) =>
  call(`/api/${game}/table/cancel`, json('POST', request), isPlaceResponse);

export function liveSocketUrl(game: LiveGame, location: { protocol: string; host: string }): string {
  const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
  return `${scheme}://${location.host}/api/live-tables/ws?game=${game === 'baccarat' ? 'BACCARAT' : 'DRAGON_TIGER'}`;
}

/** 이 테이블의 "바뀜" 알림인지. ping과 모르는 형식은 무시한다. */
export function isTableChange(data: unknown, game: LiveGame): boolean {
  if (typeof data !== 'string') return false;
  try {
    const message: unknown = JSON.parse(data);
    return isObject(message) && message.type === 'table-changed'
      && message.game === (game === 'baccarat' ? 'BACCARAT' : 'DRAGON_TIGER');
  } catch {
    return false;
  }
}

/** 남은 시간(초, 올림). 끝 시각이 없으면 null. now는 서버 시계로 맞춘 지금이다. */
export function secondsLeft(endsAt: string | null, now: number): number | null {
  if (!endsAt) return null;
  return Math.max(0, Math.ceil((Date.parse(endsAt) - now) / 1000));
}

/** 결과가 나온 뒤 지난 시간(ms). 결과가 없으면 null. */
export function sinceSettled(settledAt: string | null, now: number): number | null {
  return settledAt ? Math.max(0, now - Date.parse(settledAt)) : null;
}

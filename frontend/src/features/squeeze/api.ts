// 바카라(스퀴즈)·드래곤타이거(스퀴즈) API 클라이언트. 한 요청으로 차감·카드·정산이 끝나고, squeeze가 직접 조일 카드다.
import { call, isCard, isNumber, isObject, json, lookupRequest } from '../../shared/api/client';
import type { Card } from '../../shared/api/client';
import type { Side } from '../baccarat/api';
import { SPOTS } from '../dragonTiger/spots';
import type { Spot, Winner } from '../dragonTiger/spots';

export type SqueezeGame = 'baccarat' | 'dragon-tiger';
/** 조일 카드: 어느 쪽(PLAYER·BANKER·DRAGON·TIGER)의 몇 번째 카드(0부터)인지. */
export interface SqueezeTarget { side: 'PLAYER' | 'BANKER' | 'DRAGON' | 'TIGER'; index: number }
export interface SqueezeState { balance: number; lastRoundNo: number }

export interface BaccaratSqueezeRequest { requestId: string; target: Side; stake: number; expectedRoundNo: number }
export interface BaccaratSqueezeResult {
  requestId: string; roundId: number; roundNo: number; target: Side; stake: number;
  playerCards: Card[]; bankerCards: Card[]; playerScore: number; bankerScore: number; winner: Side;
  outcome: 'WIN' | 'LOSE' | 'PUSH'; payout: number; balanceAfter: number; squeeze: SqueezeTarget;
}

export interface DragonTigerSqueezeRequest { requestId: string; bets: { spot: Spot; stake: number }[]; expectedRoundNo: number }
export interface DragonTigerBetResult { spot: Spot; stake: number; outcome: 'WIN' | 'LOSE' | 'HALF'; payout: number }
export interface DragonTigerSqueezeResult {
  requestId: string; roundId: number; roundNo: number; dragon: Card; tiger: Card; dragonRank: number; tigerRank: number;
  winner: Winner; suitedTie: boolean; bets: DragonTigerBetResult[]; totalStake: number; totalPayout: number;
  balanceAfter: number; squeeze: SqueezeTarget;
}

const SIDES = ['PLAYER', 'BANKER', 'TIE'];
const isSqueezeTarget = (v: unknown): v is SqueezeTarget => isObject(v)
  && ['PLAYER', 'BANKER', 'DRAGON', 'TIGER'].includes(String(v.side)) && isNumber(v.index) && v.index >= 0 && v.index <= 2;
const isCards = (v: unknown): v is Card[] => Array.isArray(v) && v.length >= 2 && v.length <= 3 && v.every(isCard);

export function isBaccaratSqueezeResult(v: unknown): v is BaccaratSqueezeResult {
  return isObject(v) && typeof v.requestId === 'string' && isNumber(v.roundId) && isNumber(v.roundNo)
    && SIDES.includes(String(v.target)) && isNumber(v.stake) && isCards(v.playerCards) && isCards(v.bankerCards)
    && isNumber(v.playerScore) && isNumber(v.bankerScore) && SIDES.includes(String(v.winner))
    && ['WIN', 'LOSE', 'PUSH'].includes(String(v.outcome)) && isNumber(v.payout) && isNumber(v.balanceAfter)
    && isSqueezeTarget(v.squeeze);
}

const isBetResult = (v: unknown): v is DragonTigerBetResult => isObject(v) && SPOTS.includes(v.spot as Spot)
  && isNumber(v.stake) && ['WIN', 'LOSE', 'HALF'].includes(String(v.outcome)) && isNumber(v.payout);

export function isDragonTigerSqueezeResult(v: unknown): v is DragonTigerSqueezeResult {
  return isObject(v) && typeof v.requestId === 'string' && isNumber(v.roundId) && isNumber(v.roundNo)
    && isCard(v.dragon) && isCard(v.tiger) && isNumber(v.dragonRank) && isNumber(v.tigerRank)
    && ['DRAGON', 'TIGER', 'TIE'].includes(String(v.winner)) && typeof v.suitedTie === 'boolean'
    && Array.isArray(v.bets) && v.bets.every(isBetResult) && isNumber(v.totalStake) && isNumber(v.totalPayout)
    && isNumber(v.balanceAfter) && isSqueezeTarget(v.squeeze);
}

export const getSqueezeState = (game: SqueezeGame, signal?: AbortSignal) => call(`/api/squeeze/${game}/state`, { signal },
  (b): b is SqueezeState => isObject(b) && isNumber(b.balance) && isNumber(b.lastRoundNo));

export const playBaccarat = (request: BaccaratSqueezeRequest, signal?: AbortSignal) =>
  call('/api/squeeze/baccarat/rounds', json('POST', request, signal), isBaccaratSqueezeResult);
export const playDragonTiger = (request: DragonTigerSqueezeRequest, signal?: AbortSignal) =>
  call('/api/squeeze/dragon-tiger/rounds', json('POST', request, signal), isDragonTigerSqueezeResult);

/** 처리된 요청의 저장된 결과. 아직 처리되지 않았으면 null. */
export const lookupBaccarat = (requestId: string) => lookupRequest(requestId, isBaccaratSqueezeResult);
export const lookupDragonTiger = (requestId: string) => lookupRequest(requestId, isDragonTigerSqueezeResult);

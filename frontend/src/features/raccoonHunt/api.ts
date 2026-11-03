// 너구리 찾기 API 클라이언트. 공통 호출·오류 구분은 shared/api/client에 있다.
import { call, isNumber, isObject, json, lookupRequest } from '../../shared/api/client';
import { isCave } from './caves';
import type { Cave } from './caves';

export interface HuntResult {
  requestId: string; roundId: number; roundNo: number; cave: Cave; stake: number;
  entryCave: Cave; exitCave: Cave; outcome: 'WIN' | 'LOSE'; payout: number; balanceAfter: number;
}
export interface RaccoonHuntState { balance: number; lastRoundNo: number }
export interface HuntRequest { requestId: string; cave: Cave; stake: number; expectedRoundNo: number }

export function isHuntResult(v: unknown): v is HuntResult {
  return isObject(v) && typeof v.requestId === 'string' && isNumber(v.roundId) && isNumber(v.roundNo)
    && isCave(v.cave) && isNumber(v.stake) && isCave(v.entryCave) && isCave(v.exitCave)
    && (v.outcome === 'WIN' || v.outcome === 'LOSE') && isNumber(v.payout) && isNumber(v.balanceAfter);
}

export const getState = (signal?: AbortSignal) => call('/api/raccoon-hunt/state', { signal },
  (b): b is RaccoonHuntState => isObject(b) && isNumber(b.balance) && isNumber(b.lastRoundNo));

export const hunt = (request: HuntRequest, signal?: AbortSignal) =>
  call('/api/raccoon-hunt/rounds', json('POST', request, signal), isHuntResult);

/** 처리된 요청의 저장된 결과. 아직 처리되지 않았으면 null. */
export const lookupHunt = (requestId: string) => lookupRequest(requestId, isHuntResult);

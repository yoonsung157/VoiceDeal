// 바카라 공유 테이블의 결과 형식. 테이블 상태·베팅·취소 호출은 liveTable/api에 있다.
import { isCard, isNumber, isObject } from '../../shared/api/client';
import type { Card } from '../../shared/api/client';

export type Side = 'PLAYER' | 'BANKER' | 'TIE';
/** 한 판의 결과(정산된 판에만 있다). 내 베팅 결과는 테이블 상태의 myBets에 따로 온다. */
export interface BaccaratRound { playerCards: Card[]; bankerCards: Card[]; playerScore: number; bankerScore: number; winner: Side }

export const SIDE_NAMES: Side[] = ['PLAYER', 'BANKER', 'TIE'];
const isCards = (v: unknown) => Array.isArray(v) && v.length >= 2 && v.length <= 3 && v.every(isCard);

export function isBaccaratRound(v: unknown): v is BaccaratRound {
  return isObject(v) && isCards(v.playerCards) && isCards(v.bankerCards) && isNumber(v.playerScore)
    && isNumber(v.bankerScore) && SIDE_NAMES.includes(v.winner as Side);
}

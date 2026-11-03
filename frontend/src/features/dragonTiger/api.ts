// 드래곤 타이거 공유 테이블의 결과 형식. 테이블 상태·베팅·취소 호출은 liveTable/api에 있다.
import { isCard, isNumber, isObject } from '../../shared/api/client';
import type { Card } from '../../shared/api/client';
import type { MyBet } from '../liveTable/api';
import { SPOTS } from './spots';
import type { Spot, Winner } from './spots';

/** 한 판의 결과(정산된 판에만 있다). 카드 서열은 A=1 ~ K=13이다. */
export interface DragonTigerRound { dragon: Card; tiger: Card; dragonRank: number; tigerRank: number; winner: Winner; suitedTie: boolean }
/** 내 자리별 결과. HALF는 타이에서 드래곤·타이거 베팅의 절반을 돌려받은 경우다(서버는 LOSE와 절반 지급으로 준다). */
export interface BetResult { spot: Spot; stake: number; outcome: 'WIN' | 'LOSE' | 'HALF'; payout: number }

const isRank = (v: unknown) => isNumber(v) && Number.isInteger(v) && v >= 1 && v <= 13;

export function isDragonTigerRound(v: unknown): v is DragonTigerRound {
  return isObject(v) && isCard(v.dragon) && isCard(v.tiger) && isRank(v.dragonRank) && isRank(v.tigerRank)
    && (v.winner === 'DRAGON' || v.winner === 'TIGER' || v.winner === 'TIE') && typeof v.suitedTie === 'boolean';
}

/** 정산된 내 베팅을 자리별 결과로 바꾼다. 아직 정산 전인 베팅은 뺀다. */
export function betResults(bets: MyBet[]): BetResult[] {
  return bets.filter((b) => b.outcome !== null && SPOTS.includes(b.spot as Spot)).map((b) => {
    const payout = b.payout ?? 0;
    const outcome = b.outcome === 'WIN' ? 'WIN' : payout > 0 ? 'HALF' : 'LOSE';
    return { spot: b.spot as Spot, stake: b.stake, outcome, payout };
  });
}

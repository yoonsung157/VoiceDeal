// 판이 끝났을 때 화면 가운데에 띄우는 결과 요약. 승패·지급은 서버가 정한 값을 그대로 쓴다.
import type { RoundView } from './api';

export type ResultTone = 'win' | 'lose' | 'push';

/**
 * 손 결과로 판 전체의 승패를 정한다. 스플릿으로 이긴 손과 진 손이 섞이면 칩 증감으로 정한다.
 * 보험금만 받고 손은 진 판처럼 칩 증감이 0이어도 손이 모두 졌으면 패배로 본다.
 */
export function resultTone(round: RoundView): ResultTone {
  const outcomes = round.hands.map((hand) => hand.outcome);
  const won = outcomes.some((o) => o === 'WIN' || o === 'BLACKJACK');
  const lost = outcomes.includes('LOSE');
  if (won !== lost) return won ? 'win' : 'lose';
  if (!won) return 'push';
  const net = (round.totalPayout ?? 0) - (round.totalStake ?? 0);
  return net > 0 ? 'win' : net < 0 ? 'lose' : 'push';
}

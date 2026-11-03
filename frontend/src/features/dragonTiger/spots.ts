// 규칙은 서버(DragonTigerSpot·DragonTigerGame)가 정한다. 여기 값은 화면 표시와 요청 전 안내용이다(PROJECT.md "드래곤 타이거 규칙").
export const MIN_STAKE = 100;
export const STAKE_UNIT = 100;
export const CHIPS = [100, 500, 1000, 5000, 10_000, 50_000, 100_000];

export const SPOTS = ['DRAGON', 'TIE', 'SUITED_TIE', 'TIGER'] as const;
export type Spot = typeof SPOTS[number];
export type Winner = 'DRAGON' | 'TIGER' | 'TIE';

export const SPOT_INFO: Record<Spot, { label: string; odds: string }> = {
  DRAGON: { label: '드래곤', odds: '1:1' },
  TIE: { label: '타이', odds: '8:1' },
  SUITED_TIE: { label: '같은 무늬 타이', odds: '50:1' },
  TIGER: { label: '타이거', odds: '1:1' },
};
export const WINNER_LABELS: Record<Winner, string> = { DRAGON: '드래곤', TIGER: '타이거', TIE: '타이' };

const RANKS = ['ACE', 'TWO', 'THREE', 'FOUR', 'FIVE', 'SIX', 'SEVEN', 'EIGHT', 'NINE', 'TEN', 'JACK', 'QUEEN', 'KING'];
/** 카드 서열: A=1(가장 낮음) … K=13(가장 높음). 무늬는 승패에 쓰지 않는다. */
export const cardRank = (rank: string) => RANKS.indexOf(rank) + 1;

export type Bets = Partial<Record<Spot, number>>;
export const betTotal = (bets: Bets) => Object.values(bets).reduce<number>((sum, v) => sum + (v ?? 0), 0);
export const betList = (bets: Bets) => SPOTS.filter((spot) => bets[spot]).map((spot) => ({ spot, stake: bets[spot]! }));

/** 자리에 칩을 더한다. 최대 금액은 없다(잔액까지, 2026-11-03 사용자 결정 "싹다 배팅제한 없애고"). 한 판 합계가 잔액을 넘으면 넘지 않는 만큼만 더하고, 더할 수 없으면 null. */
export function addChip(bets: Bets, spot: Spot, amount: number, balance = Number.POSITIVE_INFINITY): Bets | null {
  const room = Math.floor(balance / STAKE_UNIT) * STAKE_UNIT - betTotal(bets);
  // 잔액을 모르면(Infinity) 나머지 계산이 NaN이 되므로 그때는 그대로 더한다.
  const add = Math.min(amount, Number.isFinite(room) ? room - (room % STAKE_UNIT) : amount);
  if (add < MIN_STAKE) return null;
  return { ...bets, [spot]: (bets[spot] ?? 0) + add };
}

/** 시작할 수 없는 이유. 시작할 수 있으면 null. */
export function blockReason(bets: Bets, balance: number): string | null {
  const total = betTotal(bets);
  if (total === 0) return '칩을 올릴 자리를 골라 주세요.';
  if (total > balance) return '잔액이 부족해요. 칩을 줄이거나 충전해 주세요.';
  return null;
}

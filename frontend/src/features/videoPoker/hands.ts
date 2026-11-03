/** 서버 VideoPokerHand와 같은 Jacks or Better 8/5 배당표(원금 포함 배수). 높은 족보부터 적는다. */
export const PAYTABLE = [
  { key: 'ROYAL_FLUSH', label: '로열 플러시', multiplier: 250 },
  { key: 'STRAIGHT_FLUSH', label: '스트레이트 플러시', multiplier: 50 },
  { key: 'FOUR_OF_A_KIND', label: '포카드', multiplier: 25 },
  { key: 'FULL_HOUSE', label: '풀하우스', multiplier: 8 },
  { key: 'FLUSH', label: '플러시', multiplier: 5 },
  { key: 'STRAIGHT', label: '스트레이트', multiplier: 4 },
  { key: 'THREE_OF_A_KIND', label: '트리플', multiplier: 3 },
  { key: 'TWO_PAIR', label: '투페어', multiplier: 2 },
  { key: 'JACKS_OR_BETTER', label: '잭 이상 원페어', multiplier: 1 },
  { key: 'NOTHING', label: '꽝', multiplier: 0 },
] as const;

export type HandKey = typeof PAYTABLE[number]['key'];
export const HAND_KEYS: readonly HandKey[] = PAYTABLE.map((row) => row.key);
export const handLabel = (key: HandKey) => PAYTABLE.find((row) => row.key === key)?.label ?? key;

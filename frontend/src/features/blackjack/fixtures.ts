// 테스트에서 쓰는 블랙잭 판 상태 예시.
import type { RoundView } from './api';

const ace = { suit: 'SPADES', rank: 'ACE' };
const ten = { suit: 'HEARTS', rank: 'KING' };
export const view: RoundView = {
  requestId: 'r', roundId: 4, roundNo: 2, version: 0, phase: 'INSURANCE', baseStake: 1000, insuranceStake: 0,
  hands: [{ cards: [ten, ten], stake: 1000, total: 20, soft: false, blackjack: false, bust: false, doubled: false, done: false, outcome: null, payout: null }],
  activeHand: 0, dealerCards: [ace], dealerTotal: 11, holeHidden: true, allowedActions: ['INSURE', 'DECLINE_INSURANCE'],
  totalStake: null, totalPayout: null, balanceAfter: 9000,
};

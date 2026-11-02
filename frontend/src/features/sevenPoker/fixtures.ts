import type { Hand, Player, RoomView } from './api';

const card = (rank: string, suit: string) => ({ rank, suit });

export const me: Player = {
  seatNo: 1, userId: 10, stack: 9_800, streetBet: 0, contributed: 200, folded: false,
  upCards: [card('KING', 'DIAMONDS'), card('NINE', 'DIAMONDS')], downCount: 2,
  downCards: [card('THREE', 'CLUBS'), card('FOUR', 'CLUBS')], chosen: true,
  handName: '탑', openHandName: '탑', payout: null,
};

export const other: Player = {
  ...me, seatNo: 2, userId: 20, upCards: [card('ACE', 'SPADES'), card('EIGHT', 'SPADES')],
  downCards: [], handName: null, openHandName: '탑',
};

export const hand: Hand = {
  roundId: 5, roundNo: 1, version: 3, phase: 'BETTING', street: 4, actorSeatNo: 1,
  deadlineAt: '2026-11-02T03:00:20Z', pot: 400, currentBet: 0, raises: 0, players: [me, other],
  myActions: { CHECK: 0, BBING: 100, QUARTER: 100, HALF: 200, FULL: 400, DIE: 0 }, showdown: false, pots: [],
};

export const room: RoomView = {
  requestId: null, roomId: 7, name: '초보방', hostUserId: 10, mySeatNo: 1,
  seats: [
    { seatNo: 1, userId: 10, nickname: '방장', host: true, away: false, leaving: false },
    { seatNo: 2, userId: 20, nickname: '손님', host: false, away: false, leaving: false },
  ],
  nextHandAt: null, hand, balance: 9_800,
};

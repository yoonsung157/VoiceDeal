import { afterEach, describe, expect, it, vi } from 'vitest';
import { act, dealRound, isRoundView } from './api';
import type { RoundView } from './api';
import { dealBlock, isNewer, newlyShown } from './rules';
import { isStale, parseUltimateCommand } from './voiceCommand';

afterEach(() => vi.unstubAllGlobals());
const c = (rank: string, suit = 'SPADES') => ({ suit, rank });
const preflop: RoundView = {
  requestId: 'r', roundId: 7, roundNo: 1, version: 0, phase: 'PREFLOP', ante: 200, trips: 100, play: 0, folded: false,
  playerCards: [c('ACE', 'HEARTS'), c('NINE', 'HEARTS')], board: [], dealerCards: [],
  playerHand: null, dealerHand: null, dealerQualifies: null, winner: null,
  allowedActions: ['PLAY_4X', 'PLAY_3X', 'CHECK'], bets: null, totalStake: 500, totalPayout: null, balanceAfter: 9_500,
};
const flop: RoundView = { ...preflop, version: 1, phase: 'FLOP', board: [c('TWO'), c('FIVE'), c('JACK')], playerHand: 'HIGH_CARD', allowedActions: ['PLAY_2X', 'CHECK'] };
const settled: RoundView = {
  ...flop, version: 2, phase: 'SETTLED', play: 400, board: [...flop.board, c('THREE'), c('EIGHT')], dealerCards: [c('KING'), c('KING', 'CLUBS')],
  dealerHand: 'ONE_PAIR', dealerQualifies: true, winner: -1, allowedActions: [],
  bets: [{ spot: 'ANTE', stake: 200, outcome: 'LOSE', payout: 0 }], totalStake: 900, totalPayout: 0,
};
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

it('받기·행동 경로로 보내고 판 형식을 검사한다', async () => {
  const fetch = vi.fn().mockResolvedValue(json(preflop));
  vi.stubGlobal('fetch', fetch);
  expect(await dealRound({ requestId: 'r', ante: 200, trips: 100, expectedRoundNo: 0 })).toEqual(preflop);
  expect(fetch.mock.calls[0][0]).toBe('/api/ultimate-holdem/rounds');
  fetch.mockResolvedValue(json(flop));
  await act(7, { requestId: 'a', action: 'CHECK', expectedVersion: 0 });
  expect(fetch.mock.calls[1][0]).toBe('/api/ultimate-holdem/rounds/7/actions');
  expect(isRoundView(settled)).toBe(true);
  expect(isRoundView({ ...preflop, board: [c('TWO')] })).toBe(false);
  expect(isRoundView({ ...preflop, phase: 'TURN' })).toBe(false);
  expect(isRoundView({ ...preflop, allowedActions: ['RAISE'] })).toBe(false);
  expect(isRoundView({ ...preflop, playerHand: 'BACK_STRAIGHT' })).toBe(false);
});

it('새로 연 카드만 차례로 뒤집고, 늦게 온 옛 상태는 무시한다', () => {
  expect(newlyShown(null, preflop)).toEqual(['player-0', 'player-1']);
  expect(newlyShown(preflop, flop)).toEqual(['board-0', 'board-1', 'board-2']);
  expect(newlyShown(flop, settled)).toEqual(['board-3', 'board-4', 'dealer-0', 'dealer-1']);
  // 프리플롭에서 바로 플레이하면 보드 5장과 딜러 카드를 모두 뒤집는다.
  expect(newlyShown(preflop, { ...settled, version: 1 })).toEqual(['board-0', 'board-1', 'board-2', 'board-3', 'board-4', 'dealer-0', 'dealer-1']);
  expect(isNewer(flop, preflop)).toBe(false);
  expect(isNewer(settled, { ...preflop, roundNo: 2 })).toBe(true);
});

it('시작할 수 없는 이유를 알려 준다', () => {
  expect(dealBlock(0, 0, 10_000)).toContain('앤티를 올려');
  expect(dealBlock(1_600, 0, 10_000)).toBeNull();
  expect(dealBlock(150, 0, 10_000)).toContain('100칩 단위');
  expect(dealBlock(500, 0, 1_400)).toContain('잔액이 부족');
  expect(dealBlock(500, 100, 1_600)).toBeNull();
});

describe('parseUltimateCommand', () => {
  it.each([
    ['4배', { kind: 'act', action: 'PLAY_4X' }],
    ['네 배 플레이', { kind: 'act', action: 'PLAY_4X' }],
    ['세배', { kind: 'act', action: 'PLAY_3X' }],
    ['2배 갈게', { kind: 'act', action: 'PLAY_2X' }],
    ['플레이', { kind: 'act', action: 'PLAY' }],
    ['체크', { kind: 'act', action: 'CHECK' }],
    ['폴드', { kind: 'act', action: 'FOLD' }],
    ['죽어', { kind: 'act', action: 'FOLD' }],
    ['앤티 오백', { kind: 'bet', spot: 'ANTE', stake: 500, start: false }],
    ['천 걸고 시작', { kind: 'bet', spot: 'ANTE', stake: 1000, start: true }],
    ['트립스 백', { kind: 'bet', spot: 'TRIPS', stake: 100, start: false }],
    ['시작', { kind: 'start' }],
    ['취소', { kind: 'clear' }],
  ])('%s', (text, expected) => {
    expect(parseUltimateCommand(text)).toEqual(expected);
  });

  it.each([
    ['체크 말고 4배', '부정'],
    ['체크하고 폴드', '하나만'],
    ['앤티 2,050', '100칩 단위'],
    ['트립스 오십', '100칩 이상'],
    ['앤티', '금액을 함께'],
    ['안녕', '알아듣지 못했어요'],
    ['앤티 오백 베팅해', '행동과 금액'],
    ['천 칩 콜', '행동과 금액'],
    ['트립스 4배', '행동과 금액'],
  ])('%s → 거부(%s)', (text, reason) => {
    const command = parseUltimateCommand(text);
    expect(command.kind).toBe('reject');
    if (command.kind === 'reject') expect(command.reason).toContain(reason);
  });
});

it('판 번호·판 버전·금액 버전이 바뀌면 오래된 음성 결과로 본다', () => {
  const t = { roundNo: 1, version: 0, stakeVersion: 3 };
  expect(isStale(t, { ...t })).toBe(false);
  expect(isStale(t, { ...t, version: 1 })).toBe(true);
  expect(isStale(t, { ...t, stakeVersion: 4 })).toBe(true);
});

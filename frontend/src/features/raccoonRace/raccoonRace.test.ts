import { describe, expect, it } from 'vitest';
import { isRaceChange, isRaceView, payoutOf, progressAt, raceSocketUrl, stakeProblem, standings } from './api';
import { parseRaceCommand } from './voiceCommand';

const splits = [
  [1000, 2000, 3000, 4000, 5000, 6000, 7000, 8000],
  [500, 1500, 2500, 3500, 4500, 5500, 6500, 7000],
  [800, 1600, 2400, 3200, 4000, 4800, 6600, 7600],
];

describe('경주 자리 계산', () => {
  it('구간 통과 시각 사이를 고르게 잇고 도착하면 1이다', () => {
    expect(progressAt(splits[0], 0)).toBe(0);
    expect(progressAt(splits[0], 500)).toBeCloseTo(1 / 16);
    expect(progressAt(splits[0], 4000)).toBeCloseTo(4 / 8);
    expect(progressAt(splits[0], 9000)).toBe(1);
  });

  it('달리는 중에는 앞선 순서, 도착한 뒤에는 먼저 들어온 순서다', () => {
    // 4.8초: 3번이 6/8, 2번이 5.3/8, 1번이 4.8/8.
    expect(standings(splits, 4800)).toEqual([3, 2, 1]);
    // 모두 도착: 2번(7.0초) → 3번(7.6초) → 1번(8.0초).
    expect(standings(splits, 99_999)).toEqual([2, 3, 1]);
  });

  it('배당과 금액 검사', () => {
    expect(payoutOf(1000)).toBe(2900);
    expect(payoutOf(100)).toBe(290);
    expect(stakeProblem(50, 1000)).toBe('100칩 이상 걸어 주세요.');
    expect(stakeProblem(150, 1000)).toBe('100칩 단위로 걸어 주세요.');
    expect(stakeProblem(2000, 1000)).toBe('잔액이 부족해요.');
    expect(stakeProblem(1000, 1000)).toBeNull();
  });
});

describe('서버 응답 검사', () => {
  const base = {
    phase: 'RUNNING', roundId: 3, roundNo: 2, phaseEndsAt: '2026-11-03T12:00:09Z', startedAt: '2026-11-03T12:00:00Z',
    serverNow: '2026-11-03T12:00:01Z', bettingSeconds: 15, payout: 2.9, splits, winner: null, watchers: 2, balance: 9000,
    myBet: { lane: 2, stake: 1000, outcome: null, payout: null }, players: [{ nickname: '너굴', lane: 2, stake: 1000, outcome: null, me: true }],
    playerCount: 1, laneTotals: [0, 1000, 0], history: [1, 3],
  };
  it('받는 형식만 받는다', () => {
    expect(isRaceView(base)).toBe(true);
    expect(isRaceView({ ...base, splits: null, phase: 'BETTING' })).toBe(true);
    expect(isRaceView({ ...base, winner: 4 })).toBe(false);
    expect(isRaceView({ ...base, myBet: { ...base.myBet, lane: 0 } })).toBe(false);
    expect(isRaceView({ ...base, splits: [[1], [2]] })).toBe(false);
  });
  it('알림과 주소', () => {
    expect(isRaceChange('{"type":"table-changed","game":"RACCOON_RACE"}')).toBe(true);
    expect(isRaceChange('{"type":"table-changed","game":"CRASH"}')).toBe(false);
    expect(isRaceChange('oops')).toBe(false);
    expect(raceSocketUrl({ protocol: 'https:', host: 'a.b' })).toBe('wss://a.b/api/live-tables/ws?game=RACCOON_RACE');
  });
});

describe('음성 명령', () => {
  it('너구리와 금액을 알아듣는다', () => {
    expect(parseRaceCommand('1번 천 걸어')).toEqual({ kind: 'bet', lane: 1, stake: 1000, start: true });
    expect(parseRaceCommand('단풍 오백 베팅')).toEqual({ kind: 'bet', lane: 3, stake: 500, start: true });
    expect(parseRaceCommand('두 번째 너구리 2천')).toEqual({ kind: 'bet', lane: 2, stake: 2000, start: false });
    expect(parseRaceCommand('회색')).toEqual({ kind: 'bet', lane: 2, stake: null, start: false });
    expect(parseRaceCommand('삼번에 삼천 걸어')).toEqual({ kind: 'bet', lane: 3, stake: 3000, start: true });
    expect(parseRaceCommand('5천 걸어')).toEqual({ kind: 'bet', lane: null, stake: 5000, start: true });
  });
  it('취소·헷갈리는 말은 따로 처리한다', () => {
    expect(parseRaceCommand('취소')).toEqual({ kind: 'cancel' });
    expect(parseRaceCommand('1번 취소').kind).toBe('reject');
    expect(parseRaceCommand('1번 말고 2번').kind).toBe('reject');
    expect(parseRaceCommand('2번 천 오백 걸어')).toEqual({ kind: 'bet', lane: 2, stake: 1500, start: true });
    expect(parseRaceCommand('1번 150 걸어').kind).toBe('reject');
    expect(parseRaceCommand('안녕').kind).toBe('reject');
  });
});

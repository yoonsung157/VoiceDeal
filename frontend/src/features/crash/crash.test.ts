import { expect, it } from 'vitest';
import { betPlace } from '../admin/betPlace';
import { isCrashChange, isCrashView, multiplierAt, msToReach, payoutAt, stageOf, stakeProblem } from './api';
import { isStale, parseCrashCommand } from './voiceCommand';

it('배수는 서버와 같은 e^(0.1t)이고 0.01 단위로 내리며 1~100배 사이다', () => {
  expect(multiplierAt(0, 0.1)).toBe(1);
  expect(multiplierAt(7000, 0.1)).toBe(2.01);
  expect(multiplierAt(-500, 0.1)).toBe(1);
  expect(multiplierAt(60_000, 0.1)).toBe(100);
  expect(msToReach(100, 0.1)).toBeCloseTo(46_052, 0);
  expect(payoutAt(1000, 2.35)).toBe(2350);
  expect(payoutAt(300, 1.07)).toBe(321);
});

it('너구리는 2배 전 걷고, 5배 전 뛰고, 5배부터 로켓을 탄다', () => {
  expect(stageOf(1)).toBe('walk');
  expect(stageOf(1.99)).toBe('walk');
  expect(stageOf(2)).toBe('run');
  expect(stageOf(4.99)).toBe('run');
  expect(stageOf(5)).toBe('rocket');
});

it('금액은 100칩 이상 100칩 단위·잔액 안이다', () => {
  expect(stakeProblem(1000, 10_000)).toBeNull();
  expect(stakeProblem(50, 10_000)).toContain('100칩 이상');
  expect(stakeProblem(150, 10_000)).toContain('100칩 단위');
  expect(stakeProblem(20_000, 10_000)).toContain('잔액');
});

it('서버 상태 형식과 크래시 알림만 받아들인다', () => {
  const view = {
    phase: 'RUNNING', roundId: 3, roundNo: 2, phaseEndsAt: null, startedAt: '2026-11-03T08:00:00Z', serverNow: '2026-11-03T08:00:05Z',
    bettingSeconds: 10, growth: 0.1, maxMultiplier: 100, crashPoint: null, watchers: 2, balance: 9000,
    myBet: { stake: 1000, cashout: null, outcome: null, payout: null },
    players: [{ nickname: '너구리', stake: 1000, cashout: null, outcome: null, me: true }], playerCount: 1, history: [1.5, 12.3],
  };
  expect(isCrashView(view)).toBe(true);
  expect(isCrashView({ ...view, phase: 'CLOSING' })).toBe(false);
  expect(isCrashView({ ...view, history: ['x'] })).toBe(false);
  expect(isCrashChange('{"type":"table-changed","game":"CRASH"}')).toBe(true);
  expect(isCrashChange('{"type":"table-changed","game":"BACCARAT"}')).toBe(false);
  expect(isCrashChange('{"type":"ping"}')).toBe(false);
});

it('음성: 멈춤·취소·금액·걸기를 알아듣는다', () => {
  for (const phrase of ['멈춰', '멈춰!', '스톱', '그만', '캐시아웃', '지금 멈춰']) expect(parseCrashCommand(phrase)).toEqual({ kind: 'cashout' });
  expect(parseCrashCommand('멈추지 마').kind).toBe('reject');
  expect(parseCrashCommand('취소')).toEqual({ kind: 'cancel' });
  expect(parseCrashCommand('천 걸어')).toEqual({ kind: 'bet', stake: 1000, start: true });
  expect(parseCrashCommand('오백 배팅')).toEqual({ kind: 'bet', stake: 500, start: true });
  expect(parseCrashCommand('5천 베팅')).toEqual({ kind: 'bet', stake: 5000, start: true });
  expect(parseCrashCommand('이천')).toEqual({ kind: 'bet', stake: 2000, start: false });
  expect(parseCrashCommand('걸어')).toEqual({ kind: 'bet', stake: null, start: true });
});

it('음성: 이상한 금액·섞인 말은 실행하지 않는다', () => {
  expect(parseCrashCommand('천오십 걸어').kind).toBe('reject');
  expect(parseCrashCommand('오십 걸어').kind).toBe('reject');
  expect(parseCrashCommand('천 걸지 마').kind).toBe('reject');
  expect(parseCrashCommand('베팅 취소하고 천').kind).toBe('reject');
  expect(parseCrashCommand('안녕하세요').kind).toBe('reject');
  expect(isStale({ roundId: 1, version: 2 }, { roundId: 1, version: 2 })).toBe(false);
  expect(isStale({ roundId: 1, version: 2 }, { roundId: 2, version: 2 })).toBe(true);
});

it('관리자 게임 기록에 크래시 멈춘 배수를 보여 준다', () => {
  expect(betPlace('CRASH', '2.35')).toBe('크래시 · 2.35배 멈춤');
  expect(betPlace('CRASH', null)).toBe('크래시');
});

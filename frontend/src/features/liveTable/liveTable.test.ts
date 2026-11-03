import { expect, it } from 'vitest';
import { parseDragonTigerCommand } from '../dragonTiger/voiceCommand';
import { revealedCards } from '../baccarat/useBaccarat';
import { isTableChange, liveSocketUrl, secondsLeft, sinceSettled } from './api';
import { spotTotalText } from './LiveStatus';

const card = { suit: 'HEARTS', rank: 'KING' };

it('남은 시간은 서버 시계 기준으로 올림하고, 지난 시간은 0 아래로 내려가지 않는다', () => {
  const now = Date.parse('2026-11-03T05:00:00.000Z');
  expect(secondsLeft('2026-11-03T05:00:14.200Z', now)).toBe(15);
  expect(secondsLeft('2026-11-03T04:59:59Z', now)).toBe(0);
  expect(secondsLeft(null, now)).toBeNull();
  expect(sinceSettled('2026-11-03T05:00:01Z', now)).toBe(0);
  expect(sinceSettled('2026-11-03T04:59:58Z', now)).toBe(2000);
});

it('공유 테이블 알림 주소와 이 테이블 알림만 고른다', () => {
  expect(liveSocketUrl('baccarat', { protocol: 'https:', host: 'x.io' })).toBe('wss://x.io/api/live-tables/ws?game=BACCARAT');
  expect(liveSocketUrl('dragon-tiger', { protocol: 'http:', host: 'localhost:5173' })).toBe('ws://localhost:5173/api/live-tables/ws?game=DRAGON_TIGER');
  expect(isTableChange('{"type":"table-changed","game":"BACCARAT"}', 'baccarat')).toBe(true);
  expect(isTableChange('{"type":"table-changed","game":"BACCARAT"}', 'dragon-tiger')).toBe(false);
  expect(isTableChange('{"type":"ping"}', 'baccarat')).toBe(false);
  expect(isTableChange('not json', 'baccarat')).toBe(false);
});

it('바카라 카드는 결과가 나온 뒤 1.3초마다 한 장씩 열린다', () => {
  const round = { playerCards: [card, card, card], bankerCards: [card, card], playerScore: 0, bankerScore: 0, winner: 'TIE' as const };
  expect(revealedCards(round, 0)).toBe(0);
  expect(revealedCards(round, 1300)).toBe(1);
  expect(revealedCards(round, 60_000)).toBe(5);
  expect(revealedCards(round, null)).toBe(5);
});

it('자리별 합계는 모두의 베팅을 금액·인원으로 보여 준다', () => {
  const view = { totals: [{ spot: 'PLAYER', amount: 32_000, players: 5 }] } as Parameters<typeof spotTotalText>[0];
  expect(spotTotalText(view, 'PLAYER')).toBe('전체 32,000칩 · 5명');
  expect(spotTotalText(view, 'BANKER')).toBeNull();
});

it('드래곤 타이거 음성: "걸어"는 바로 걸기, "취소"만 말하면 베팅 취소', () => {
  expect(parseDragonTigerCommand('드래곤 천 걸어')).toEqual({ kind: 'bet', spot: 'DRAGON', stake: 1000, start: true });
  expect(parseDragonTigerCommand('베팅')).toEqual({ kind: 'bet', spot: null, stake: null, start: true });
  expect(parseDragonTigerCommand('취소')).toEqual({ kind: 'cancel' });
  expect(parseDragonTigerCommand('베팅 취소해')).toEqual({ kind: 'cancel' });
  expect(parseDragonTigerCommand('드래곤 취소').kind).toBe('reject');
});

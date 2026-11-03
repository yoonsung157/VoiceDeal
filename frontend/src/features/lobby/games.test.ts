import { expect, it } from 'vitest';
import { isRecentGames } from './api';
import { ago, GAMES, gameByType, GROUPS } from './games';

it('모든 게임이 분류 하나에만 들어가고 서버 게임 종류와 짝이 맞는다', () => {
  const grouped = GROUPS.flatMap((group) => group.games);
  expect([...grouped].sort()).toEqual(GAMES.map((game) => game.key).sort());
  expect(gameByType('SEVEN_POKER')?.key).toBe('poker');
  expect(gameByType('NOPE')).toBeUndefined();
});

it('최근 시각을 짧게 적고 응답 형식을 검사한다', () => {
  const now = Date.parse('2026-11-03T12:00:00Z');
  expect(ago('2026-11-03T11:59:40Z', now)).toBe('방금');
  expect(ago('2026-11-03T11:55:00Z', now)).toBe('5분 전');
  expect(ago('2026-11-03T09:00:00Z', now)).toBe('3시간 전');
  expect(ago('2026-11-01T11:00:00Z', now)).toBe('2일 전');
  expect(ago('2026-11-03T12:05:00Z', now)).toBe('방금');
  expect(isRecentGames([{ game: 'SLOT', lastPlayedAt: '2026-11-03T11:00:00Z' }])).toBe(true);
  expect(isRecentGames([{ game: 'SLOT' }])).toBe(false);
});

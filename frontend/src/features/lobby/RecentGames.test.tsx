// @vitest-environment jsdom
import { act, cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';

// 테스트마다 정한 결과를 돌려주는 가짜 recentGames.
const fake = vi.hoisted(() => ({ next: (): Promise<unknown> => new Promise(() => {}) }));
vi.mock('./api', () => ({ recentGames: vi.fn(() => fake.next()) }));
import { SERVER_BACK } from '../../shared/api/serverBack';
import { placeholderCount, RecentGames } from './RecentGames';
const memory = (value: string | null) => ({ get: () => value, set: () => {}, remove: () => {} });
const flush = () => act(async () => { await Promise.resolve(); });

beforeEach(() => { localStorage.clear(); fake.next = () => new Promise(() => {}); });
afterEach(cleanup);

it('빈 칸 수는 지난번 개수(0~4)를 쓰고, 처음이거나 이상한 값이면 4칸이다', () => {
  expect(placeholderCount(memory(null))).toBe(4);
  expect(placeholderCount(memory('2'))).toBe(2);
  expect(placeholderCount(memory('0'))).toBe(0);
  for (const bad of ['', '7', '-1', '1.5', 'x']) expect(placeholderCount(memory(bad))).toBe(4);
});

it('불러오는 동안 제목과 빈 칸 틀을 먼저 그리고, 다 불러오면 그 자리에 게임 칸을 채운 뒤 개수를 기억한다', async () => {
  localStorage.setItem('voicedeal.recentGameCount', '2');
  let resolve: (v: unknown) => void = () => {};
  fake.next = () => new Promise((r) => { resolve = r; });
  const { container } = render(<RecentGames />);
  expect(screen.getByText('최근 플레이한 게임')).toBeTruthy();
  expect(container.querySelectorAll('.game-card-placeholder')).toHaveLength(2);

  resolve([{ game: 'BACCARAT', lastPlayedAt: new Date().toISOString() }]);
  await flush();
  expect(container.querySelectorAll('.game-card-placeholder')).toHaveLength(0);
  expect(container.querySelectorAll('a.game-card')).toHaveLength(1);
  expect(localStorage.getItem('voicedeal.recentGameCount')).toBe('1');
});

it('플레이한 게임이 없거나 못 불러와도 틀은 남기고 안내 한 줄을 보인다', async () => {
  fake.next = () => Promise.resolve([]);
  render(<RecentGames />);
  await flush();
  expect(screen.getByText(/아직 플레이한 게임이 없어요/)).toBeTruthy();
  expect(localStorage.getItem('voicedeal.recentGameCount')).toBe('0');
  cleanup();

  fake.next = () => Promise.reject(new Error('down'));
  render(<RecentGames />);
  await flush();
  expect(screen.getByText('최근 게임을 불러오지 못했어요.')).toBeTruthy();
  expect(screen.getByText('최근 플레이한 게임')).toBeTruthy();
});

it('못 불러온 뒤 서버가 돌아왔다는 알림이 오면 새로고침 없이 다시 불러와 채운다', async () => {
  fake.next = () => Promise.reject(new Error('down'));
  const { container } = render(<RecentGames />);
  await flush();
  expect(screen.getByText('최근 게임을 불러오지 못했어요.')).toBeTruthy();

  fake.next = () => Promise.resolve([{ game: 'BACCARAT', lastPlayedAt: new Date().toISOString() }]);
  await act(async () => { window.dispatchEvent(new Event(SERVER_BACK)); await Promise.resolve(); });
  await flush();
  expect(screen.queryByText('최근 게임을 불러오지 못했어요.')).toBeNull();
  expect(container.querySelectorAll('a.game-card')).toHaveLength(1);
});

// @vitest-environment jsdom
import { act, cleanup, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';

const fake = vi.hoisted(() => ({ next: (): Promise<unknown> => new Promise(() => {}) }));
vi.mock('./api', () => ({ ranking: vi.fn(() => fake.next()) }));
import { RankingSection } from './RankingSection';

afterEach(cleanup);

it('불러오는 동안 제목과 3줄 자리를 먼저 그리고, 다 불러오면 같은 자리에 순위를 채운다', async () => {
  let resolve: (v: unknown) => void = () => {};
  fake.next = () => new Promise((r) => { resolve = r; });
  const { container } = render(<RankingSection />);
  expect(screen.getByText('칩 랭킹')).toBeTruthy();
  expect(container.querySelectorAll('.placeholder-row')).toHaveLength(3);

  resolve({ items: [{ rank: 1, nickname: '하나', balance: 20000 }] });
  await act(async () => { await Promise.resolve(); });
  expect(container.querySelectorAll('.placeholder-row')).toHaveLength(0);
  expect(screen.getByText('20,000칩')).toBeTruthy();
});

it('못 불러오면 틀은 남기고 안내 한 줄을 보인다', async () => {
  fake.next = () => Promise.reject(new Error('down'));
  render(<RankingSection />);
  await act(async () => { await Promise.resolve(); });
  expect(screen.getByText('랭킹을 불러오지 못했어요.')).toBeTruthy();
});

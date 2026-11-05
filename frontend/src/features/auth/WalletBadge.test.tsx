// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';

// 서버 대신 가짜 잔액·충전을 쓰고, 소리는 어떤 이름으로 불렸는지만 본다.
const fake = vi.hoisted(() => ({ balance: 1000, played: [] as string[] }));
vi.mock('../../shared/api/client', async (original) => ({
  ...(await original<typeof import('../../shared/api/client')>()),
  getBalance: vi.fn(async () => ({ balance: fake.balance })),
  topUp: vi.fn(async () => ({ balanceAfter: 10_050, remainingToday: 3 })),
}));
vi.mock('../../shared/sound/engine', () => ({ playSound: (name: string) => { fake.played.push(name); return true; } }));
import { CHIPS_CHANGED } from '../../shared/api/client';
import { WalletBadge } from './WalletBadge';

beforeEach(() => { fake.balance = 1000; fake.played = []; vi.useFakeTimers({ shouldAdvanceTime: true }); });
afterEach(() => { cleanup(); vi.useRealTimers(); });

async function changed(balance: number) {
  fake.balance = balance;
  await act(async () => { window.dispatchEvent(new Event(CHIPS_CHANGED)); await vi.advanceTimersByTimeAsync(400); });
}

it('처음 읽은 잔액에는 소리를 내지 않고, 오르면 받는 소리·크게 오르면 큰 이김 소리, 줄면 소리 없음', async () => {
  render(<WalletBadge userId={1} />);
  await screen.findByText('1,000 칩');
  expect(fake.played).toEqual([]);
  await changed(900);
  await changed(2_900);
  await changed(202_900);
  await waitFor(() => expect(screen.getByText('202,900 칩')).toBeTruthy());
  expect(fake.played).toEqual(['payout', 'bigWin']);
});

it('무료 충전은 충전 소리 하나만 낸다(뒤이은 잔액 다시 읽기로 받는 소리가 겹치지 않음)', async () => {
  fake.balance = 50;
  render(<WalletBadge userId={1} />);
  await screen.findByText('50 칩');
  await act(async () => { fireEvent.click(screen.getByRole('button', { name: '무료 충전' })); });
  await screen.findByText('10,050 칩');
  await changed(10_050);
  expect(fake.played).toEqual(['topUp']);
});

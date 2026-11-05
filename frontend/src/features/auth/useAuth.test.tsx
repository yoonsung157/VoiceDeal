// @vitest-environment jsdom
import { act, cleanup, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { ApiError, UncertainError } from '../../shared/api/client';

// 서버 대신 차례로 정한 결과를 돌려주는 가짜 getMe.
const fake = vi.hoisted(() => ({ results: [] as Array<() => Promise<unknown>>, calls: 0 }));
vi.mock('./api', () => ({
  getMe: vi.fn(() => { fake.calls++; const next = fake.results.shift(); return next ? next() : new Promise(() => {}); }),
}));
import { AUTH_MAX_RETRIES, AUTH_RETRY_MS, useAuth } from './useAuth';

const me = { id: 1, username: 'tester' };
const down = () => Promise.reject(new UncertainError('서버 오류 502'));

beforeEach(() => { fake.results = []; fake.calls = 0; vi.useFakeTimers(); });
afterEach(() => { cleanup(); vi.useRealTimers(); });

it('연결 실패·502면 다시 연결 중으로 두고 몇 초 뒤 다시 확인해, 서버가 돌아오면 로그인 상태가 된다', async () => {
  fake.results = [down, down, () => Promise.resolve(me)];
  const { result } = renderHook(() => useAuth());
  await act(async () => { await vi.advanceTimersByTimeAsync(0); });
  expect(result.current.state).toEqual({ status: 'reconnecting' });
  await act(async () => { await vi.advanceTimersByTimeAsync(AUTH_RETRY_MS); });
  expect(result.current.state).toEqual({ status: 'reconnecting' });
  await act(async () => { await vi.advanceTimersByTimeAsync(AUTH_RETRY_MS); });
  expect(result.current.state).toEqual({ status: 'authenticated', me });
  expect(fake.calls).toBe(3);
});

it('401은 다시 확인하지 않고 바로 로그인 화면으로 간다', async () => {
  fake.results = [() => Promise.reject(new ApiError(401, 'UNAUTHORIZED', '로그인 필요'))];
  const { result } = renderHook(() => useAuth());
  await act(async () => { await vi.advanceTimersByTimeAsync(AUTH_RETRY_MS * 3); });
  expect(result.current.state).toEqual({ status: 'anonymous' });
  expect(fake.calls).toBe(1);
});

it('계속 안 되면 정한 횟수만큼만 다시 확인하고 새로고침을 안내한다', async () => {
  fake.results = Array.from({ length: AUTH_MAX_RETRIES + 5 }, () => down);
  const { result } = renderHook(() => useAuth());
  await act(async () => { await vi.advanceTimersByTimeAsync(AUTH_RETRY_MS * (AUTH_MAX_RETRIES + 5)); });
  expect(result.current.state).toMatchObject({ status: 'error' });
  expect(fake.calls).toBe(AUTH_MAX_RETRIES + 1);
});

it('화면을 떠나면 다시 확인을 멈춘다', async () => {
  fake.results = [down, () => Promise.resolve(me)];
  const { unmount } = renderHook(() => useAuth());
  await act(async () => { await vi.advanceTimersByTimeAsync(0); });
  unmount();
  await act(async () => { await vi.advanceTimersByTimeAsync(AUTH_RETRY_MS * 2); });
  expect(fake.calls).toBe(1);
});

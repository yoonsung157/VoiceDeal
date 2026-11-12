// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import type { Storage } from '../../shared/storage';
import { SERVER_BACK } from '../../shared/api/serverBack';
import { DISMISSED_NOTICE_KEY, localToIso } from './api';
import type { Notice } from './api';
import { NoticeBar } from './NoticeBar';

afterEach(() => { cleanup(); vi.useRealTimers(); });

function memory(initial: Record<string, string> = {}) {
  const data: Record<string, string> = { ...initial };
  const storage: Storage = { get: (k) => data[k] ?? null, set: (k, v) => { data[k] = v; }, remove: (k) => { delete data[k]; } };
  return { storage, data };
}
const notice = (id: number, body: string): Notice => ({ id, body, startsAt: '2026-11-12 10:00:00+09', endsAt: '2026-11-12 23:00:00+09' });

it('공지가 있으면 띠를 보이고, 닫으면 그 번호를 적어 다시 안 띄운다', async () => {
  const { storage, data } = memory();
  const load = vi.fn(async () => notice(7, '오늘 밤 11시 점검'));
  const { unmount } = render(<NoticeBar load={load} storage={storage} />);
  expect(await screen.findByText('오늘 밤 11시 점검')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: '공지 닫기' }));
  expect(screen.queryByText('오늘 밤 11시 점검')).toBeNull();
  expect(data[DISMISSED_NOTICE_KEY]).toBe('7');
  unmount();
  render(<NoticeBar load={load} storage={storage} />);
  await act(async () => { await Promise.resolve(); });
  expect(screen.queryByText('오늘 밤 11시 점검')).toBeNull();
});

it('닫은 것과 다른 새 공지는 다시 보인다', async () => {
  const { storage } = memory({ [DISMISSED_NOTICE_KEY]: '7' });
  render(<NoticeBar load={async () => notice(8, '새 공지')} storage={storage} />);
  expect(await screen.findByText('새 공지')).toBeTruthy();
});

it('공지가 없거나 불러오지 못하면 아무것도 보이지 않는다', async () => {
  const { storage } = memory();
  const { container, unmount } = render(<NoticeBar load={async () => null} storage={storage} />);
  await act(async () => { await Promise.resolve(); });
  expect(container.innerHTML).toBe('');
  unmount();
  const failed = render(<NoticeBar load={() => Promise.reject(new Error('down'))} storage={storage} />);
  await act(async () => { await Promise.resolve(); });
  expect(failed.container.innerHTML).toBe('');
});

it('몇 분마다, 그리고 서버가 돌아오면 공지를 다시 읽는다', async () => {
  vi.useFakeTimers();
  const { storage } = memory();
  let body = '첫 공지';
  const load = vi.fn(async () => notice(1, body));
  render(<NoticeBar load={load} storage={storage} refreshMs={60_000} />);
  await act(async () => { await Promise.resolve(); });
  expect(load).toHaveBeenCalledTimes(1);
  body = '바뀐 공지';
  await act(async () => { await vi.advanceTimersByTimeAsync(60_000); });
  expect(load).toHaveBeenCalledTimes(2);
  expect(screen.getByText('바뀐 공지')).toBeTruthy();
  await act(async () => { window.dispatchEvent(new Event(SERVER_BACK)); await Promise.resolve(); });
  expect(load).toHaveBeenCalledTimes(3);
});

it('datetime-local 값을 시간대가 붙은 ISO로 바꾸고, 빈 값·잘못된 값은 null', () => {
  expect(localToIso('2026-11-12T23:00')).toMatch(/^2026-11-1[23]T\d{2}:00:00\.000Z$/);
  expect(localToIso('')).toBeNull();
  expect(localToIso('내일')).toBeNull();
});

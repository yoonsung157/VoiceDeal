// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';

const fake = vi.hoisted(() => ({ send: vi.fn() }));
vi.mock('./api', async (original) => ({ ...(await original<typeof import('./api')>()), sendMessage: fake.send }));
import { MessageComposer } from './MessageComposer';

beforeEach(() => { sessionStorage.clear(); fake.send.mockReset(); });
afterEach(cleanup);

it('결과를 모르는 보내기는 새로고침해도 남고, 다시 확인할 때 같은 요청 ID를 쓴다', async () => {
  // 2026-11-11 점검 ⑫: 예전에는 새로고침하면 대기 요청을 잃고 새 ID로 다시 보내 칩이 두 번 갈 수 있었다.
  fake.send.mockRejectedValueOnce(new TypeError('network down'));
  const first = render(<MessageComposer onSent={() => {}} />);
  fireEvent.click(screen.getByLabelText('활성 회원 전체'));
  fireEvent.change(screen.getByLabelText('제목'), { target: { value: '이벤트' } });
  fireEvent.change(screen.getByLabelText('내용'), { target: { value: '칩을 드려요' } });
  fireEvent.change(screen.getByLabelText(/함께 보낼 칩/), { target: { value: '1000' } });
  await act(async () => { fireEvent.click(screen.getByRole('button', { name: '보내기' })); });
  const sentId = fake.send.mock.calls[0][0].requestId as string;
  first.unmount();

  // 새로고침한 것처럼 다시 그린다.
  fake.send.mockResolvedValueOnce({ requestId: sentId, messageId: 1, audience: 'ALL', recipients: 3, chips: 1000 });
  render(<MessageComposer onSent={() => {}} />);
  expect(screen.getByText(/새로고침 전에 보낸 요청/)).toBeTruthy();
  await act(async () => { fireEvent.click(screen.getByRole('button', { name: '같은 요청 확인·재시도' })); });
  expect(fake.send.mock.calls[1][0].requestId).toBe(sentId);
  expect(sessionStorage.getItem('voicedeal.admin.pendingMessage')).toBeNull();
});

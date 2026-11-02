import { afterEach, expect, it, vi } from 'vitest';
import { answerError, ask, askError, isMyInquiries } from './api';
afterEach(() => vi.unstubAllGlobals());

it('문의 제목·내용과 답변 길이를 검사한다', () => {
  expect(askError(' ', '내용')).toBeDefined();
  expect(askError('가'.repeat(61), '내용')).toBeDefined();
  expect(askError('제목', '가'.repeat(1001))).toBeDefined();
  expect(askError('충전 문의', '충전이 안 돼요.')).toBeUndefined();
  expect(answerError('  ')).toBeDefined();
  expect(answerError('확인했어요.')).toBeUndefined();
});
it('답변이 없거나 있는 내 문의 목록을 받아들인다', () => {
  const base = { id: 1, title: '문의', body: '내용', createdAt: '2026-11-03 10:00:00+00' };
  expect(isMyInquiries({ items: [{ ...base, answer: null, answeredAt: null }, { ...base, id: 2, answer: '답', answeredAt: 'x' }], total: 2, open: 1, page: 0, pageSize: 20 })).toBe(true);
  expect(isMyInquiries({ items: [{ id: 1 }], total: 1, open: 0, page: 0, pageSize: 20 })).toBe(false);
});
it('같은 문의 확인은 요청 ID와 본문을 바꾸지 않고 재전송한다', async () => {
  const command = { requestId: 'saved-request', title: '충전 문의', body: '충전이 안 돼요.' };
  const fetcher = vi.fn().mockImplementation(async () => new Response(JSON.stringify({ requestId: 'saved-request', inquiryId: 4 })));
  vi.stubGlobal('fetch', fetcher);
  await ask(command); await ask(command);
  expect(fetcher.mock.calls[0][1].body).toBe(fetcher.mock.calls[1][1].body);
  expect(fetcher.mock.calls[0][0]).toBe('/api/inquiries');
});

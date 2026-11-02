import { afterEach, expect, it, vi } from 'vitest';
import { applyClaim, applyRead, claimChips, deleteMessages, deleteNotice, isInbox } from './api';
import type { Inbox } from './api';
import { messageError } from '../admin/api';

afterEach(() => vi.unstubAllGlobals());
const inbox: Inbox = { total: 2, unread: 2, unclaimed: 1, page: 0, pageSize: 20, items: [
  { id: 7, title: '보상', body: '이벤트', chips: 500, createdAt: '2026-11-02 16:00:00+09', read: false, claimed: false },
  { id: 6, title: '공지', body: '점검', chips: 0, createdAt: '2026-11-01 16:00:00+09', read: false, claimed: false },
] };

it('응답 구조를 검사한다', () => {
  expect(isInbox(inbox)).toBe(true);
  expect(isInbox({ ...inbox, items: [{ id: 1 }] })).toBe(false);
});
it('읽음과 받기는 해당 메시지만 바꾸고 두 번 세지 않는다', () => {
  const read = applyRead(inbox, 6);
  expect(read.unread).toBe(1); expect(applyRead(read, 6)).toBe(read);
  const claimed = applyClaim(inbox, 7);
  expect(claimed).toMatchObject({ unread: 1, unclaimed: 0 });
  expect(claimed.items[0]).toMatchObject({ read: true, claimed: true });
  expect(applyClaim(claimed, 7)).toBe(claimed);
});
it('삭제는 범위를 보내고 남긴 칩 메시지를 알려 준다', async () => {
  const fetcher = vi.fn().mockImplementation(async () => new Response(JSON.stringify({ deleted: 2, kept: 1 })));
  vi.stubGlobal('fetch', fetcher);
  expect(await deleteMessages('READ')).toEqual({ deleted: 2, kept: 1 });
  expect(fetcher.mock.calls[0][0]).toBe('/api/messages/delete');
  expect(fetcher.mock.calls[0][1].body).toBe('{"scope":"READ"}');
  expect(deleteNotice({ deleted: 2, kept: 1 })).toBe('메시지 2개를 지웠어요. 받지 않은 칩이 있는 메시지 1개는 남겨 두었어요.');
  expect(deleteNotice({ deleted: 0, kept: 0 })).toBe('지울 메시지가 없어요.');
});
it('받기 재시도는 같은 요청 ID를 보낸다', async () => {
  const fetcher = vi.fn().mockImplementation(async () => new Response(JSON.stringify({ requestId: 'k', messageId: 7, amount: 500, balanceAfter: 10500 })));
  vi.stubGlobal('fetch', fetcher);
  await claimChips(7, 'k'); await claimChips(7, 'k');
  expect(fetcher.mock.calls[0][0]).toBe('/api/messages/7/claim');
  expect(fetcher.mock.calls[0][1].body).toBe(fetcher.mock.calls[1][1].body);
});
it.each([
  ['', false, '제목', '내용', '0'], ['0', false, '제목', '내용', '0'], ['3', false, '', '내용', '0'], ['3', false, '제목', ' ', '0'],
  ['3', false, '제목', '내용', '-1'], ['3', false, '제목', '내용', '1.5'], ['3', false, '제목', '내용', '10000001'], ['3', false, 'x'.repeat(61), '내용', '0'],
])('보낼 수 없는 메시지 %#', (target, everyone, title, body, chips) => expect(messageError(target, everyone, title, body, chips)).toBeDefined());
it('전체 발송은 회원 번호 없이 보낼 수 있다', () => {
  expect(messageError('', true, '점검 안내', '오늘 밤 점검', '0')).toBeUndefined();
  expect(messageError('3', false, '보상', '축하해요', '10000000')).toBeUndefined();
});

import { call, isNumber, isObject, json } from '../../shared/api/client';

export interface InboxItem { id: number; title: string; body: string; chips: number; createdAt: string; read: boolean; claimed: boolean }
export interface Inbox { items: InboxItem[]; total: number; unread: number; unclaimed: number; page: number; pageSize: number }
export interface ClaimResult { requestId: string; messageId: number; amount: number; balanceAfter: number }
export interface DeleteResult { deleted: number; kept: number }

export const isInboxItem = (v: unknown): v is InboxItem => isObject(v) && isNumber(v.id) && typeof v.title === 'string'
  && typeof v.body === 'string' && isNumber(v.chips) && typeof v.createdAt === 'string' && typeof v.read === 'boolean' && typeof v.claimed === 'boolean';
export const isInbox = (v: unknown): v is Inbox => isObject(v) && Array.isArray(v.items) && v.items.every(isInboxItem)
  && isNumber(v.total) && isNumber(v.unread) && isNumber(v.unclaimed) && isNumber(v.page) && isNumber(v.pageSize);
const isClaimResult = (v: unknown): v is ClaimResult => isObject(v) && typeof v.requestId === 'string'
  && isNumber(v.messageId) && isNumber(v.amount) && isNumber(v.balanceAfter);

export const getInbox = (signal?: AbortSignal) => call('/api/messages', { signal }, isInbox);
export const markRead = (id: number) => call(`/api/messages/${id}/read`, json('POST', {}), (v): v is undefined => v === undefined);
const isDeleteResult = (v: unknown): v is DeleteResult => isObject(v) && isNumber(v.deleted) && isNumber(v.kept);
/** READ는 읽은 메시지만, ALL은 전부 지운다. 받지 않은 칩이 붙은 메시지는 서버가 남긴다. */
export const deleteMessages = (scope: 'READ' | 'ALL') => call('/api/messages/delete', json('POST', { scope }), isDeleteResult);
export const deleteNotice = ({ deleted, kept }: DeleteResult) => [
  deleted ? `메시지 ${deleted}개를 지웠어요.` : '지울 메시지가 없어요.',
  kept ? `받지 않은 칩이 있는 메시지 ${kept}개는 남겨 두었어요.` : '',
].filter(Boolean).join(' ');
/** 결과가 불명확하면 같은 requestId로 다시 보내야 두 번 받지 않는다. */
export const claimChips = (id: number, requestId: string) => call(`/api/messages/${id}/claim`,
  json('POST', { requestId }, AbortSignal.timeout(15000)), isClaimResult);

/** 받는 동안 다른 메시지를 열어도 목록 상태는 메시지 번호로만 바꾼다. */
export function applyRead(inbox: Inbox, id: number): Inbox {
  const target = inbox.items.find((item) => item.id === id);
  if (!target || target.read) return inbox;
  return { ...inbox, unread: Math.max(0, inbox.unread - 1), items: inbox.items.map((item) => item.id === id ? { ...item, read: true } : item) };
}
export function applyClaim(inbox: Inbox, id: number): Inbox {
  const target = inbox.items.find((item) => item.id === id);
  if (!target || target.claimed) return inbox;
  const read = applyRead(inbox, id);
  return { ...read, unclaimed: Math.max(0, read.unclaimed - 1), items: read.items.map((item) => item.id === id ? { ...item, claimed: true } : item) };
}

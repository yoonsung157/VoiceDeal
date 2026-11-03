import { call, isNumber, isObject, json } from '../../shared/api/client';

export const MAX_OPEN = 3;
/** ignoredAt: 관리자가 답변 없이 닫은 시각. 닫은 문의는 답변 대기 개수에 세지 않는다. */
export interface Inquiry { id: number; title: string; body: string; createdAt: string; answer: string | null; answeredAt: string | null; ignoredAt?: string | null }
export interface MyInquiries { items: Inquiry[]; total: number; open: number; page: number; pageSize: number }
export interface AskCommand { requestId: string; title: string; body: string }
export interface AskResult { requestId: string; inquiryId: number }
export interface AnswerCommand { requestId: string; answer: string }
export interface AnswerResult { requestId: string; inquiryId: number; messageId: number | null }
export interface IgnoreCommand { requestId: string; ignored: boolean }
export interface IgnoreResult { requestId: string; inquiryId: number; ignored: boolean }
export type InquiryStatus = 'OPEN' | 'ANSWERED' | 'IGNORED' | 'ALL';

const optionalText = (v: unknown) => v === null || v === undefined || typeof v === 'string';
export const isInquiry = (v: unknown): v is Inquiry => isObject(v) && isNumber(v.id)
  && ['title', 'body', 'createdAt'].every((key) => typeof v[key] === 'string') && optionalText(v.answer) && optionalText(v.answeredAt) && optionalText(v.ignoredAt);
export const isMyInquiries = (v: unknown): v is MyInquiries => isObject(v) && Array.isArray(v.items) && v.items.every(isInquiry)
  && isNumber(v.total) && isNumber(v.open) && isNumber(v.page) && isNumber(v.pageSize);
const isAskResult = (v: unknown): v is AskResult => isObject(v) && typeof v.requestId === 'string' && isNumber(v.inquiryId);
const isAnswerResult = (v: unknown): v is AnswerResult => isObject(v) && typeof v.requestId === 'string' && isNumber(v.inquiryId)
  && (v.messageId === null || v.messageId === undefined || isNumber(v.messageId));

export const myInquiries = (page: number, signal: AbortSignal) => call(`/api/inquiries?page=${page}`, { signal }, isMyInquiries);
export const ask = (command: AskCommand) => call('/api/inquiries', json('POST', command, AbortSignal.timeout(15000)), isAskResult);
export const answer = (id: number, command: AnswerCommand) =>
  call(`/api/admin/inquiries/${id}/answer`, json('POST', command, AbortSignal.timeout(15000)), isAnswerResult);
const isIgnoreResult = (v: unknown): v is IgnoreResult => isObject(v) && typeof v.requestId === 'string' && isNumber(v.inquiryId)
  && typeof v.ignored === 'boolean';
export const ignore = (id: number, command: IgnoreCommand) =>
  call(`/api/admin/inquiries/${id}/ignore`, json('POST', command, AbortSignal.timeout(15000)), isIgnoreResult);
export const adminInquiries = (query: string, signal: AbortSignal) => call('/api/admin/inquiries?' + query, { signal },
  (v): v is { items: Record<string, unknown>[]; total: number; page: number; pageSize: number } =>
    isObject(v) && Array.isArray(v.items) && v.items.every(isObject) && isNumber(v.total) && isNumber(v.page) && isNumber(v.pageSize));

export function askError(title: string, body: string): string | undefined {
  if (!title.trim() || title.trim().length > 60) return '제목을 1~60자로 입력해 주세요.';
  if (!body.trim() || body.trim().length > 1000) return '내용을 1~1,000자로 입력해 주세요.';
}
export function answerError(text: string): string | undefined {
  if (!text.trim() || text.trim().length > 1000) return '답변을 1~1,000자로 입력해 주세요.';
}

import { call, isNumber, isObject, json } from '../../shared/api/client';

/** 화면 위 공지 띠. 서버는 지금 기간 안이고 내리지 않은 공지 하나만 돌려준다(없으면 null). */
export interface Notice { id: number; body: string; startsAt: string; endsAt: string }
export interface AdminNotice extends Notice { createdAt: string; createdBy: string; closedAt: string | null; closedBy: string | null; showing: boolean }
export interface NoticeCommand { requestId: string; body: string; startsAt?: string; endsAt: string }

export const isNotice = (v: unknown): v is Notice => isObject(v) && isNumber(v.id)
  && typeof v.body === 'string' && typeof v.startsAt === 'string' && typeof v.endsAt === 'string';
const isAdminNotice = (v: unknown): v is AdminNotice => isNotice(v) && isObject(v) && typeof v.createdAt === 'string'
  && typeof v.showing === 'boolean';

export const currentNotice = (signal?: AbortSignal) => call('/api/notice', { signal },
  (v): v is { notice: Notice | null } => isObject(v) && (v.notice == null || isNotice(v.notice)))
  .then((body) => body.notice ?? null);
export const adminNotices = (signal?: AbortSignal) => call('/api/admin/notices', { signal },
  (v): v is AdminNotice[] => Array.isArray(v) && v.every(isAdminNotice));
export const createNotice = (command: NoticeCommand) => call('/api/admin/notices', json('POST', command, AbortSignal.timeout(15000)),
  (v): v is { notice: Notice } => isObject(v) && isNotice(v.notice));
export const closeNotice = (id: number, requestId: string) => call(`/api/admin/notices/${id}/close`, json('POST', { requestId }, AbortSignal.timeout(15000)),
  (v): v is { noticeId: number } => isObject(v) && isNumber(v.noticeId));

/** 회원이 닫은 공지 번호. 같은 공지는 다시 띄우지 않고, 새 공지(다른 번호)는 다시 보인다. */
export const DISMISSED_NOTICE_KEY = 'voicedeal:dismissed-notice';
/** 공지 띠를 다시 읽는 간격. 가만히 열어 둔 화면에도 새 공지가 뜨게 한다. */
export const NOTICE_REFRESH_MS = 5 * 60 * 1000;

/** datetime-local 입력값(한국 시간으로 본 브라우저 시각)을 시간대가 붙은 ISO 문자열로. 잘못된 값이면 null. */
export function localToIso(value: string): string | null {
  if (!value) return null;
  const time = new Date(value);
  return Number.isNaN(time.getTime()) ? null : time.toISOString();
}

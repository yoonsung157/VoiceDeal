import { call, isNumber, isObject, json } from '../../shared/api/client';

/** 회원 오류 신고. clientErrors는 브라우저가 모아 둔 최근 화면 오류(최대 20줄)다. */
export interface ReportCommand { requestId: string; message: string; route: string; userAgent: string; appVersion: string; clientErrors: string[];
  images: { mimeType: string; data: string }[] }
export interface ReportResult { requestId: string; reportId: number }
export interface ResolveCommand { requestId: string; resolved: boolean }
export type ReportStatus = 'OPEN' | 'RESOLVED' | 'ALL';

const isReportResult = (v: unknown): v is ReportResult => isObject(v) && typeof v.requestId === 'string' && isNumber(v.reportId);
const isResolveResult = (v: unknown): v is { requestId: string; reportId: number; resolved: boolean } =>
  isObject(v) && typeof v.requestId === 'string' && isNumber(v.reportId) && typeof v.resolved === 'boolean';

export const sendReport = (command: ReportCommand) => call('/api/error-reports', json('POST', command, AbortSignal.timeout(15000)), isReportResult);
export const adminReports = (query: string, signal: AbortSignal) => call('/api/admin/error-reports?' + query, { signal },
  (v): v is { items: Record<string, unknown>[]; total: number; page: number; pageSize: number } =>
    isObject(v) && Array.isArray(v.items) && v.items.every(isObject) && isNumber(v.total) && isNumber(v.page) && isNumber(v.pageSize));
/** 관리자 화면의 신고 사진 주소(1~3번째). 같은 출처라 로그인 쿠키로 열린다. */
export const reportImageUrl = (id: number, position: number) => `/api/admin/error-reports/${id}/images/${position}`;
export const resolveReport = (id: number, command: ResolveCommand) =>
  call(`/api/admin/error-reports/${id}/resolve`, json('POST', command, AbortSignal.timeout(15000)), isResolveResult);

export function reportError(text: string): string | undefined {
  if (!text.trim() || text.trim().length > 1000) return '어떤 문제가 있었는지 1~1,000자로 적어 주세요.';
}

/** 관리자 화면에서 JSON 글자로 온 화면 오류 목록을 줄 목록으로 바꾼다. 모양이 다르면 빈 목록. */
export function parseClientErrors(raw: unknown): string[] {
  if (typeof raw !== 'string') return [];
  try { const value: unknown = JSON.parse(raw); return Array.isArray(value) ? value.filter((line): line is string => typeof line === 'string') : []; }
  catch { return []; }
}

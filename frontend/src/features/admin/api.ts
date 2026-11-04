import { call, isNumber, isObject, json } from '../../shared/api/client';
import { isBackupStatus } from './backup';
import type { BackupStatus } from './backup';
import { isServerStatus } from './server';
import type { ServerStatus } from './server';
import { isDatabaseStatus } from './database';
import type { DatabaseStatus } from './database';

/** status: ACTIVE·SUSPENDED(정지)·WITHDRAWN(탈퇴). 상세 조회에는 마지막 상태 변경의 사유·관리자와 오늘 무료 충전 쓴 횟수·한도가 함께 온다. */
export interface Member { id: number; login_id: string; nickname: string; chip_balance: number; status: string; role: string; created_at: string;
  suspended_at?: string | null; withdrawn_at?: string | null; status_reason?: string | null; status_changed_at?: string | null; status_admin_login_id?: string | null;
  top_up_used_today?: number; top_up_limit_today?: number }
export type MemberStatus = 'ACTIVE' | 'SUSPENDED' | 'WITHDRAWN';
export const STATUS_LABELS: Record<string, string> = { ACTIVE: '활동 중', SUSPENDED: '정지', WITHDRAWN: '탈퇴' };
export interface StatusCommand { requestId: string; status: MemberStatus; reason: string }
export interface StatusResult { requestId: string; userId: number; statusBefore: string; statusAfter: string; reason: string }
export type Row = Record<string, unknown>;
export interface Page<T> { items: T[]; total: number; page: number; pageSize: number }
export interface Dashboard { date: string; timezone: string; members: Row; games: Row[]; openRooms: number; openInquiries: number; openErrorReports?: number; offsiteBackup?: BackupStatus; server?: ServerStatus; database?: DatabaseStatus }
export interface BalanceCommand { requestId: string; expectedBalance: number; balance: number; reason: string }
export interface BalanceResult { requestId: string; userId: number; balanceBefore: number; balanceAfter: number; delta: number; reason: string }
export const isMember = (v: unknown): v is Member => isObject(v) && isNumber(v.id) && isNumber(v.chip_balance)
  && ['login_id','nickname','status','role','created_at'].every((key) => typeof v[key] === 'string');
function isPage<T>(check: (v: unknown) => v is T) {
  return (v: unknown): v is Page<T> => isObject(v) && Array.isArray(v.items) && v.items.every(check)
    && isNumber(v.total) && isNumber(v.page) && isNumber(v.pageSize);
}
export const isBalanceResult = (v: unknown): v is BalanceResult => isObject(v) && typeof v.requestId === 'string'
  && isNumber(v.userId) && isNumber(v.balanceBefore) && isNumber(v.balanceAfter) && isNumber(v.delta) && typeof v.reason === 'string';
export const dashboard = (signal: AbortSignal) => call('/api/admin/dashboard', { signal }, (v): v is Dashboard =>
  isObject(v) && typeof v.date === 'string' && typeof v.timezone === 'string' && isObject(v.members)
  && Array.isArray(v.games) && v.games.every(isObject) && isNumber(v.openRooms) && isNumber(v.openInquiries)
  && (v.offsiteBackup === undefined || isBackupStatus(v.offsiteBackup)) && (v.server === undefined || isServerStatus(v.server))
  && (v.database === undefined || isDatabaseStatus(v.database)));
export const members = (query: string, signal: AbortSignal) => call('/api/admin/users?' + query, { signal }, isPage(isMember));
export const member = (id: number, signal?: AbortSignal) => call(`/api/admin/users/${id}`, { signal }, isMember);
export const history = (kind: 'transactions' | 'games', query: string, signal: AbortSignal) => call('/api/admin/' + kind + '?' + query, { signal }, isPage(isObject));
export const changeBalance = (id: number, command: BalanceCommand) => call(`/api/admin/users/${id}/balance`,
  json('POST', command, AbortSignal.timeout(15000)), isBalanceResult);

const isStatusResult = (v: unknown): v is StatusResult => isObject(v) && typeof v.requestId === 'string' && isNumber(v.userId)
  && typeof v.statusBefore === 'string' && typeof v.statusAfter === 'string' && typeof v.reason === 'string';
export const changeStatus = (id: number, command: StatusCommand) => call(`/api/admin/users/${id}/status`,
  json('POST', command, AbortSignal.timeout(15000)), isStatusResult);
export const statusReasonError = (reason: string) =>
  reason.trim().length < 5 || reason.trim().length > 300 ? '사유를 5~300자로 입력해 주세요.' : undefined;

/** 그 회원에게 오늘(한국 시간)만 무료 충전을 더 준다. 한 번에 1~20번. */
export const TOP_UP_BONUS_MAX = 20;
export interface TopUpBonusCommand { requestId: string; extra: number; reason: string }
export interface TopUpBonusResult { requestId: string; userId: number; extra: number; usedToday: number; limitToday: number; reason: string }
export const isTopUpBonusResult = (v: unknown): v is TopUpBonusResult => isObject(v) && typeof v.requestId === 'string' && isNumber(v.userId)
  && isNumber(v.extra) && isNumber(v.usedToday) && isNumber(v.limitToday) && typeof v.reason === 'string';
export const grantTopUps = (id: number, command: TopUpBonusCommand) => call(`/api/admin/users/${id}/top-up-bonus`,
  json('POST', command, AbortSignal.timeout(15000)), isTopUpBonusResult);
export function topUpBonusError(text: string, reason: string): string | undefined {
  if (!/^\d+$/.test(text) || Number(text) < 1 || Number(text) > TOP_UP_BONUS_MAX) return `더 줄 횟수를 1~${TOP_UP_BONUS_MAX}번으로 입력해 주세요.`;
  return statusReasonError(reason);
}

export function balanceError(text: string, reason: string): string | undefined {
  if (!/^\d+$/.test(text) || !Number.isSafeInteger(Number(text)) || Number(text) > 1_000_000_000_000) return '잔액은 0~1,000,000,000,000 사이의 정수로 입력해 주세요.';
  if (reason.trim().length < 5 || reason.trim().length > 300) return '변경 사유를 5~300자로 입력해 주세요.';
}

/** userId가 null이면 지금 활성인 회원 전체에게 보낸다. */
export interface MessageCommand { requestId: string; userId: number | null; title: string; body: string; chips: number }
export interface MessageResult { requestId: string; messageId: number; audience: 'USER' | 'ALL'; recipients: number; chips: number }
export const isMessageResult = (v: unknown): v is MessageResult => isObject(v) && typeof v.requestId === 'string'
  && isNumber(v.messageId) && (v.audience === 'USER' || v.audience === 'ALL') && isNumber(v.recipients) && isNumber(v.chips);
export const sendMessage = (command: MessageCommand) => call('/api/admin/messages', json('POST', command, AbortSignal.timeout(15000)), isMessageResult);
export const sentMessages = (query: string, signal: AbortSignal) => call('/api/admin/messages?' + query, { signal }, isPage(isObject));

export function messageError(target: string, everyone: boolean, title: string, body: string, chips: string): string | undefined {
  if (!everyone && (!/^\d+$/.test(target) || Number(target) < 1 || !Number.isSafeInteger(Number(target)))) return '받을 회원 번호를 입력해 주세요.';
  if (!title.trim() || title.trim().length > 60) return '제목을 1~60자로 입력해 주세요.';
  if (!body.trim() || body.trim().length > 1000) return '내용을 1~1,000자로 입력해 주세요.';
  if (!/^\d+$/.test(chips) || Number(chips) > 10_000_000) return '보낼 칩은 0~10,000,000 사이의 정수로 입력해 주세요.';
}

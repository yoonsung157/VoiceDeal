import { call, isNumber, isObject, json } from '../../shared/api/client';

/** cardBack·dealer·nameFrame·nameColor·tableFelt는 상점에서 착용한 상품 ID다. */
export interface Me { id: number; loginId: string; nickname: string; balance: number; role?: 'USER' | 'ADMIN'; cardBack?: string; dealer?: string; nameFrame?: string; nameColor?: string; tableFelt?: string }

const optionalText = (v: unknown) => v === undefined || typeof v === 'string';
export const isMe = (b: unknown): b is Me => isObject(b) && isNumber(b.id) && typeof b.loginId === 'string'
  && typeof b.nickname === 'string' && isNumber(b.balance) && (b.role === undefined || b.role === 'USER' || b.role === 'ADMIN')
  && optionalText(b.cardBack) && optionalText(b.dealer) && optionalText(b.nameFrame) && optionalText(b.nameColor) && optionalText(b.tableFelt);
// 204 응답은 본문이 없다.
const noBody = (b: unknown): b is undefined => b === undefined;

export const getMe = (signal?: AbortSignal) => call('/api/me', { signal }, isMe);
export const signUp = (loginId: string, password: string, nickname: string) =>
  call('/api/auth/signup', json('POST', { loginId, password, nickname }), isMe);
export const logIn = (loginId: string, password: string) => call('/api/auth/login', json('POST', { loginId, password }), isMe);
export const logOut = () => call('/api/auth/logout', { method: 'POST' }, noBody);
export const changeNickname = (nickname: string) => call('/api/me/nickname', json('PATCH', { nickname }), isMe);
export const changePassword = (currentPassword: string, newPassword: string) =>
  call('/api/me/password', json('POST', { currentPassword, newPassword }), noBody);
export const withdraw = (password: string) => call('/api/me', json('DELETE', { password }), noBody);

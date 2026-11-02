import { call, isNumber, isObject, json } from '../../shared/api/client';

export interface Me { id: number; loginId: string; nickname: string; balance: number; role?: 'USER' | 'ADMIN' }

export const isMe = (b: unknown): b is Me => isObject(b) && isNumber(b.id) && typeof b.loginId === 'string'
  && typeof b.nickname === 'string' && isNumber(b.balance) && (b.role === undefined || b.role === 'USER' || b.role === 'ADMIN');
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

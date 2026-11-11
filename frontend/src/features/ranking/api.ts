import { call, isNumber, isObject } from '../../shared/api/client';

/** 로비 칩 랭킹 상위 3명. 관리자·정지·탈퇴 회원은 서버가 뺀다. 로그인 전에도 볼 수 있다. */
export interface RankingEntry { rank: number; nickname: string; balance: number; nameFrame?: string; nameColor?: string }
export interface Ranking { items: RankingEntry[] }

const isEntry = (v: unknown): v is RankingEntry => isObject(v) && isNumber(v.rank) && typeof v.nickname === 'string' && isNumber(v.balance)
  && (v.nameFrame === undefined || typeof v.nameFrame === 'string') && (v.nameColor === undefined || typeof v.nameColor === 'string');
export const isRanking = (v: unknown): v is Ranking => isObject(v) && Array.isArray(v.items) && v.items.every(isEntry);
export const ranking = (signal: AbortSignal) => call('/api/ranking', { signal }, isRanking);

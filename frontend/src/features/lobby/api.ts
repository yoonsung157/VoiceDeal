import { call, isObject } from '../../shared/api/client';

/** 최근 플레이한 게임(게임마다 마지막으로 건 시각, 최근 순 최대 4개). 로그인한 회원만. */
export interface RecentGame { game: string; lastPlayedAt: string }

const isRecent = (v: unknown): v is RecentGame => isObject(v) && typeof v.game === 'string' && typeof v.lastPlayedAt === 'string';
export const isRecentGames = (v: unknown): v is RecentGame[] => Array.isArray(v) && v.every(isRecent);
export const recentGames = (signal: AbortSignal) => call('/api/me/recent-games', { signal }, isRecentGames);

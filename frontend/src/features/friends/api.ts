import { call, isNumber, isObject, json } from '../../shared/api/client';
import { parseRoute } from '../../app/routes';
import type { Route } from '../../app/routes';

// 친구와 멀티 게임 초대(FriendService). 접속 중·받은 요청·초대는 상단의 FriendPulse가 15초마다 받는다.
export type InviteGame = 'SEVEN_POKER' | 'HILO' | 'HOLDEM';
export const GAME_LABELS: Record<InviteGame, string> = { SEVEN_POKER: '세븐 포커', HILO: '하이로우', HOLDEM: '텍사스 홀덤' };
const GAME_PATHS: Record<InviteGame, string> = { SEVEN_POKER: 'seven-poker', HILO: 'hilo', HOLDEM: 'holdem' };
export const roomHref = (game: InviteGame, roomId: number) => `#/${GAME_PATHS[game]}/${roomId}`;

export interface Person { userId: number; nickname: string; nameFrame: string; nameColor?: string }
export interface Friend extends Person { online: boolean; room: { game: InviteGame; roomId: number; name: string } | null }
export interface Invite { id: number; from: Person; to: Person; game: InviteGame; createdAt: string; expiresAt: string }
export interface Overview { friends: Friend[]; incoming: Person[]; outgoing: Person[]; invitesIn: Invite[]; invitesOut: Invite[] }
export interface Started { inviteId: number; game: InviteGame; roomId: number }
export interface Pulse { incomingRequests: number; invitesIn: Invite[]; started: Started[] }
export type Relation = 'NONE' | 'FRIEND' | 'INCOMING' | 'OUTGOING';
export interface Found extends Person { relation: Relation }

const isGame = (v: unknown): v is InviteGame => v === 'SEVEN_POKER' || v === 'HILO' || v === 'HOLDEM';
const isPerson = (v: unknown): v is Person => isObject(v) && isNumber(v.userId) && typeof v.nickname === 'string' && typeof v.nameFrame === 'string' && (v.nameColor === undefined || typeof v.nameColor === 'string');
const isRoom = (v: unknown) => isObject(v) && isGame(v.game) && isNumber(v.roomId) && typeof v.name === 'string';
const isFriend = (v: unknown): v is Friend => isPerson(v) && isObject(v) && typeof v.online === 'boolean' && (v.room === null || isRoom(v.room));
const isInvite = (v: unknown): v is Invite => isObject(v) && isNumber(v.id) && isPerson(v.from) && isPerson(v.to) && isGame(v.game)
  && typeof v.createdAt === 'string' && typeof v.expiresAt === 'string';
const isStarted = (v: unknown): v is Started => isObject(v) && isNumber(v.inviteId) && isGame(v.game) && isNumber(v.roomId);
const list = <T,>(check: (v: unknown) => v is T) => (v: unknown): v is T[] => Array.isArray(v) && v.every(check);
export const isOverview = (v: unknown): v is Overview => isObject(v) && list(isFriend)(v.friends) && list(isPerson)(v.incoming)
  && list(isPerson)(v.outgoing) && list(isInvite)(v.invitesIn) && list(isInvite)(v.invitesOut);
export const isPulse = (v: unknown): v is Pulse => isObject(v) && isNumber(v.incomingRequests) && list(isInvite)(v.invitesIn) && list(isStarted)(v.started);
const isFound = (v: unknown): v is Found => isPerson(v) && isObject(v) && typeof v.relation === 'string'
  && ['NONE', 'FRIEND', 'INCOMING', 'OUTGOING'].includes(v.relation);
const none = (v: unknown): v is undefined => v === undefined;

export const getOverview = (signal?: AbortSignal) => call('/api/friends', { signal }, isOverview);
export const getPulse = (signal?: AbortSignal) => call('/api/friends/pulse', { signal }, isPulse);
export const searchPeople = (nickname: string, signal?: AbortSignal) =>
  call(`/api/friends/search?nickname=${encodeURIComponent(nickname)}`, { signal }, list(isFound));
export const requestFriend = (userId: number) => call(`/api/friends/${userId}/request`, json('POST', {}),
  (v): v is { relation: Relation } => isObject(v) && typeof v.relation === 'string');
export const acceptFriend = (userId: number) => call(`/api/friends/${userId}/accept`, json('POST', {}), none);
export const declineFriend = (userId: number) => call(`/api/friends/${userId}/decline`, json('POST', {}), none);
export const removeFriend = (userId: number) => call(`/api/friends/${userId}/remove`, json('POST', {}), none);
export const inviteFriend = (userId: number, game: InviteGame) => call(`/api/friends/${userId}/invite`, json('POST', { game }), isInvite);
export const acceptInvite = (id: number) => call(`/api/friends/invites/${id}/accept`, json('POST', {}, AbortSignal.timeout(15000)), isStarted);
export const declineInvite = (id: number) => call(`/api/friends/invites/${id}/decline`, json('POST', {}), none);
export const cancelInvite = (id: number) => call(`/api/friends/invites/${id}/cancel`, json('POST', {}), none);

/** 남은 초(0 아래로 내려가지 않음). 서버 시계 기준이라 브라우저 시계가 어긋나면 표시만 어긋난다. */
export const secondsLeft = (expiresAt: string, now = Date.now()) => Math.max(0, Math.round((Date.parse(expiresAt) - now) / 1000));

const NOT_PLAYING: Route[] = ['home', 'friends', 'my', 'shop', 'admin', 'voice-lab'];
const ROOM_GAMES: Route[] = ['seven-poker', 'holdem', 'hilo'];

/**
 * 지금 게임을 하고 있는 화면인지. 로비·친구·마이페이지·상점·관리자와 포커 계열 방 목록은 아니다.
 * 게임 중이면 초대가 받아들여져도 바로 옮기지 않고 "방으로 가기"를 보여 준다(2026-11-11 점검 ⑰).
 */
export function isPlaying(hash: string): boolean {
  const route = parseRoute(hash);
  if (NOT_PLAYING.includes(route)) return false;
  if (ROOM_GAMES.includes(route)) return /^#\/[a-z-]+\/\d+/.test(hash);
  return true;
}

/** 내가 보낸 초대가 받아들여져 아직 들어가지 않은 방. 이미 처리했거나 지금 그 방 주소면 null. */
export function nextStarted(pulse: Pulse, handled: ReadonlySet<number>, hash: string): Started | null {
  for (const started of pulse.started) {
    if (handled.has(started.inviteId)) continue;
    if (hash.split('?')[0] === roomHref(started.game, started.roomId)) continue;
    return started;
  }
  return null;
}

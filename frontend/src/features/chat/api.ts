// 게임 화면 채팅 API(docs/개발가이드.md "채팅 API"). 알림은 "바뀜"만 오고 화면은 최근 메시지를 다시 읽는다.
import { call, isNumber, isObject, json } from '../../shared/api/client';
import { parseRoomId } from '../../app/routes';
import type { Route } from '../../app/routes';

export interface ChatMessage { id: number; nickname: string; body: string; createdAt: string; mine: boolean; admin: boolean; nameFrame?: string; nameColor?: string }
export interface ChatPage { channel: string; messages: ChatMessage[]; canModerate: boolean }

export const MAX_LENGTH = 200;

const isMessage = (v: unknown): v is ChatMessage => isObject(v) && isNumber(v.id) && typeof v.nickname === 'string'
  && typeof v.body === 'string' && typeof v.createdAt === 'string' && typeof v.mine === 'boolean' && typeof v.admin === 'boolean'
  && (v.nameFrame === undefined || typeof v.nameFrame === 'string') && (v.nameColor === undefined || typeof v.nameColor === 'string');
export const isChatPage = (v: unknown): v is ChatPage => isObject(v) && typeof v.channel === 'string'
  && Array.isArray(v.messages) && v.messages.every(isMessage) && typeof v.canModerate === 'boolean';

export const getChat = (channel: string, signal?: AbortSignal) =>
  call(`/api/chat?channel=${encodeURIComponent(channel)}`, { signal }, isChatPage);
export const sendChat = (channel: string, body: string) => call('/api/chat', json('POST', { channel, body }), isMessage);
export const deleteChat = (id: number) => call(`/api/chat/${id}`, { method: 'DELETE' }, (b): b is unknown => true);

/** 채팅이 있는 게임 화면. 방이 있는 게임은 방 안에서만 방별 채널을 쓴다(방 목록 화면은 게임 채널). */
const GAME_ROUTES: Route[] = ['baccarat', 'blackjack', 'seven-poker', 'slot', 'roulette', 'sic-bo', 'video-poker', 'dragon-tiger',
  'raccoon-hunt', 'ultimate-holdem', 'holdem', 'hilo', 'crash', 'raccoon-race', 'baccarat-squeeze', 'dragon-tiger-squeeze'];
const ROOM_ROUTES = ['seven-poker', 'holdem', 'hilo'] as const;

/** 지금 화면의 채팅 채널. 게임 화면이 아니면 null. */
export function chatChannel(route: Route, hash: string): string | null {
  if (!GAME_ROUTES.includes(route)) return null;
  const roomGame = ROOM_ROUTES.find((game) => game === route);
  const room = roomGame ? parseRoomId(hash, roomGame) : null;
  return room !== null ? `${route}/${room}` : route;
}

export function chatSocketUrl(channel: string, location: { protocol: string; host: string }): string {
  return `${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/api/chat/ws?channel=${encodeURIComponent(channel)}`;
}

/** 이 채널의 "바뀜" 알림인지. ping과 모르는 형식은 무시한다. */
export function isChatChange(data: unknown, channel: string): boolean {
  if (typeof data !== 'string') return false;
  try {
    const message: unknown = JSON.parse(data);
    return isObject(message) && message.type === 'chat-changed' && message.channel === channel;
  } catch {
    return false;
  }
}

/** 보낼 글자 수(이모지 하나를 한 글자로). */
export const charCount = (text: string) => [...text.trim()].length;

/** "오후 3:05"처럼 시각만. */
export const chatTime = (iso: string) => new Date(iso).toLocaleTimeString('ko-KR', { hour: 'numeric', minute: '2-digit' });

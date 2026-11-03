import { expect, it } from 'vitest';
import { charCount, chatChannel, chatSocketUrl, isChatChange, isChatPage } from './api';

it('게임 화면마다 채널이 있고, 방이 있는 게임은 방 안에서만 방별 채널이다', () => {
  expect(chatChannel('baccarat', '#/baccarat')).toBe('baccarat');
  expect(chatChannel('crash', '#/crash')).toBe('crash');
  expect(chatChannel('seven-poker', '#/seven-poker')).toBe('seven-poker');
  expect(chatChannel('seven-poker', '#/seven-poker/12')).toBe('seven-poker/12');
  expect(chatChannel('holdem', '#/holdem/7')).toBe('holdem/7');
  expect(chatChannel('hilo', '#/hilo/5')).toBe('hilo/5');
  expect(chatChannel('home', '#/')).toBeNull();
  expect(chatChannel('my', '#/my')).toBeNull();
  expect(chatChannel('admin', '#/admin')).toBeNull();
  expect(chatChannel('voice-lab', '#/voice-lab')).toBeNull();
});

it('알림 주소와 알림 형식, 응답 형식을 확인한다', () => {
  expect(chatSocketUrl('seven-poker/12', { protocol: 'https:', host: 'example.test' }))
    .toBe('wss://example.test/api/chat/ws?channel=seven-poker%2F12');
  expect(isChatChange('{"type":"chat-changed","channel":"crash"}', 'crash')).toBe(true);
  expect(isChatChange('{"type":"chat-changed","channel":"baccarat"}', 'crash')).toBe(false);
  expect(isChatChange('{"type":"ping"}', 'crash')).toBe(false);
  expect(isChatChange('oops', 'crash')).toBe(false);
  const page = { channel: 'crash', canModerate: false,
    messages: [{ id: 1, nickname: '너구리', body: '안녕', createdAt: '2026-11-03T09:00:00Z', mine: true, admin: false }] };
  expect(isChatPage(page)).toBe(true);
  expect(isChatPage({ ...page, messages: [{ id: 1 }] })).toBe(false);
});

it('글자 수는 앞뒤 공백을 빼고 이모지를 한 글자로 센다', () => {
  expect(charCount('  안녕  ')).toBe(2);
  expect(charCount('😀😀')).toBe(2);
  expect(charCount('')).toBe(0);
});

// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { ApiError } from '../../shared/api/client';
import type { ChatMessage, ChatPage } from './api';

// 서버 대신 가짜 API와 알림을 쓴다. notify()가 "바뀜" 알림 한 번이다(소켓이 열릴 때도 한 번 온다).
const api = vi.hoisted(() => ({ page: null as unknown as ChatPage, getChat: vi.fn(), sendChat: vi.fn(), deleteChat: vi.fn() }));
const socket = vi.hoisted(() => ({ onChange: null as (() => void) | null, stop: vi.fn() }));
vi.mock('./api', async (original) => ({
  ...(await original<typeof import('./api')>()),
  getChat: api.getChat, sendChat: api.sendChat, deleteChat: api.deleteChat,
}));
vi.mock('../sevenPoker/socket', () => ({
  watchChanges: ({ onChange }: { onChange: () => void }) => { socket.onChange = onChange; onChange(); return socket.stop; },
}));
import { GameChat } from './GameChat';

let nextId = 1;
const message = (body: string, more: Partial<ChatMessage> = {}): ChatMessage =>
  ({ id: nextId++, nickname: '손님', body, createdAt: '2026-11-03T12:00:00Z', mine: false, admin: false, ...more });
async function notify(...added: ChatMessage[]) {
  api.page = { ...api.page, messages: [...api.page.messages, ...added] };
  await act(async () => { socket.onChange?.(); });
}

beforeEach(() => {
  nextId = 1;
  api.page = { channel: 'blackjack', messages: [message('안녕하세요')], canModerate: false };
  api.getChat.mockImplementation(async () => api.page);
  api.sendChat.mockImplementation(async (_channel: string, body: string) => message(body, { mine: true }));
  api.deleteChat.mockResolvedValue(undefined);
});
afterEach(() => { cleanup(); vi.clearAllMocks(); });

// 열려 있으면 아이콘과 × 둘 다 "채팅 닫기"라 자리로 고른다.
const fab = () => document.querySelector<HTMLButtonElement>('.chat-fab')!;
const closeButton = () => document.querySelector<HTMLButtonElement>('.chat-close')!;
async function openChat() {
  render(<GameChat channel="blackjack" title="블랙잭" />);
  await waitFor(() => expect(api.getChat).toHaveBeenCalledWith('blackjack'));
  fireEvent.click(fab());
  return screen.getByLabelText('채팅 메시지') as HTMLInputElement;
}

it('아이콘을 누르면 이 게임 채팅창이 열리고 입력칸에 바로 쓸 수 있다', async () => {
  const input = await openChat();
  expect(screen.getByRole('region', { name: '블랙잭 채팅' })).toBeTruthy();
  expect(await screen.findByText('안녕하세요')).toBeTruthy();
  expect(document.activeElement).toBe(input);
  expect(fab().getAttribute('aria-expanded')).toBe('true');
});

it('Esc나 × 로 닫는다', async () => {
  await openChat();
  fireEvent.keyDown(window, { key: 'Escape' });
  expect(screen.queryByRole('region', { name: '블랙잭 채팅' })).toBeNull();
  fireEvent.click(fab());
  fireEvent.click(closeButton());
  expect(screen.queryByRole('region', { name: '블랙잭 채팅' })).toBeNull();
});

it('닫혀 있는 동안 온 다른 사람 메시지만 아이콘에 숫자로 보이고, 열면 사라진다', async () => {
  render(<GameChat channel="blackjack" title="블랙잭" />);
  await waitFor(() => expect(api.getChat).toHaveBeenCalled());
  // 들어올 때 이미 있던 메시지는 본 것으로 친다.
  expect(fab().getAttribute('aria-label')).toBe('채팅 열기');
  await notify(message('하이'), message('내 말', { mine: true }), message('반가워요'));
  expect(fab().getAttribute('aria-label')).toBe('채팅 열기, 새 메시지 2개');
  expect(screen.getByText('2')).toBeTruthy();
  fireEvent.click(fab());
  fireEvent.click(closeButton());
  expect(fab().getAttribute('aria-label')).toBe('채팅 열기');
});

it('보내면 입력칸을 비우고 목록을 다시 읽는다', async () => {
  const input = await openChat();
  const send = screen.getByRole('button', { name: '보내기' }) as HTMLButtonElement;
  expect(send.disabled).toBe(true);
  fireEvent.change(input, { target: { value: '  잘 부탁해요  ' } });
  api.page = { ...api.page, messages: [...api.page.messages, message('잘 부탁해요', { mine: true })] };
  fireEvent.submit(input.closest('form')!);
  await waitFor(() => expect(input.value).toBe(''));
  expect(api.sendChat).toHaveBeenCalledWith('blackjack', '  잘 부탁해요  ');
  expect(await screen.findByText('잘 부탁해요')).toBeTruthy();
});

it('200자를 넘기면 보내지 않고 글자 수를 알린다(이모지는 한 글자)', async () => {
  const input = await openChat();
  fireEvent.change(input, { target: { value: '😀'.repeat(200) } });
  expect((screen.getByRole('button', { name: '보내기' }) as HTMLButtonElement).disabled).toBe(false);
  expect(screen.getByText('200/200자')).toBeTruthy();
  fireEvent.change(input, { target: { value: '가'.repeat(201) } });
  expect((screen.getByRole('button', { name: '보내기' }) as HTMLButtonElement).disabled).toBe(true);
  expect(screen.getByText('200자까지 보낼 수 있어요 (201자)')).toBeTruthy();
  fireEvent.submit(input.closest('form')!);
  expect(api.sendChat).not.toHaveBeenCalled();
});

it('서버가 거절하면 이유를 보여주고 입력은 남긴다', async () => {
  api.sendChat.mockRejectedValueOnce(new ApiError(429, 'CHAT_TOO_FAST', '너무 빨라요. 잠시 뒤 보내 주세요.'));
  const input = await openChat();
  fireEvent.change(input, { target: { value: '하이' } });
  fireEvent.submit(input.closest('form')!);
  expect(await screen.findByText('너무 빨라요. 잠시 뒤 보내 주세요.')).toBeTruthy();
  expect(input.value).toBe('하이');
});

it('지우기 버튼은 관리자에게만 보이고 누르면 그 메시지를 지운다', async () => {
  await openChat();
  await screen.findByText('안녕하세요');
  expect(screen.queryByRole('button', { name: '손님의 메시지 지우기' })).toBeNull();
  cleanup();
  api.page = { ...api.page, canModerate: true };
  await openChat();
  fireEvent.click(await screen.findByRole('button', { name: '손님의 메시지 지우기' }));
  await waitFor(() => expect(api.deleteChat).toHaveBeenCalledWith(1));
});

it('화면을 떠나면 알림 연결을 닫는다', async () => {
  const { unmount } = render(<GameChat channel="blackjack" title="블랙잭" />);
  await waitFor(() => expect(api.getChat).toHaveBeenCalled());
  unmount();
  expect(socket.stop).toHaveBeenCalled();
});

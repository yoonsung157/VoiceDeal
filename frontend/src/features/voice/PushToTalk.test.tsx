// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { PushToTalk } from './PushToTalk';
import type { VoiceSession } from './session';

// 상시 듣기가 쓰는 브라우저 인식을 흉내 낸다. 만든 인식은 recognitions에 쌓여 테스트가 문장을 들려준다.
type Handler<E> = ((event: E) => void) | null;
class FakeRecognition {
  lang = ''; continuous = false; interimResults = true;
  onstart: Handler<void> = null; onend: Handler<void> = null;
  onresult: Handler<{ resultIndex: number; results: unknown[] }> = null; onerror: Handler<{ error: string }> = null;
  start = vi.fn(); abort = vi.fn();
  constructor() { recognitions.push(this); }
  hear(transcript: string) { this.onresult?.({ resultIndex: 0, results: [Object.assign([{ transcript }], { isFinal: true })] }); }
}
let recognitions: FakeRecognition[] = [];
const browser = window as unknown as { SpeechRecognition?: unknown };

beforeEach(() => {
  recognitions = [];
  browser.SpeechRecognition = FakeRecognition;
  // jsdom에는 포인터 잡기가 없다.
  HTMLElement.prototype.setPointerCapture = vi.fn();
});
afterEach(() => { cleanup(); delete browser.SpeechRecognition; vi.restoreAllMocks(); });

function fakeSession() {
  return { cancel: vi.fn(), finish: vi.fn(async () => {}) };
}
function setup(props: Partial<Parameters<typeof PushToTalk>[0]> = {}) {
  const session = fakeSession();
  const onBegin = vi.fn();
  const onHeard = vi.fn();
  const view = render(<PushToTalk session={session as unknown as VoiceSession} busy={false} recording={false} disabled={false}
    onBegin={onBegin} label="누르고 말하기" onHeard={onHeard} canListen {...props} />);
  const ptt = () => screen.getByRole('button', { name: '누르는 동안 말하기' }) as HTMLButtonElement;
  return { session, onBegin, onHeard, ptt, view };
}

it('누르면 녹음을 시작하고 놓으면 끝낸다', () => {
  const { session, onBegin, ptt } = setup();
  fireEvent.pointerDown(ptt(), { button: 0, pointerId: 1 });
  expect(onBegin).toHaveBeenCalledTimes(1);
  // 누르고 있는 동안 다시 눌러도 새로 시작하지 않는다.
  fireEvent.pointerDown(ptt(), { button: 0, pointerId: 2 });
  expect(onBegin).toHaveBeenCalledTimes(1);
  fireEvent.pointerUp(ptt(), { pointerId: 1 });
  expect(session.finish).toHaveBeenCalledTimes(1);
});

it('오른쪽 버튼이나 처리 중에는 시작하지 않는다', () => {
  const { onBegin, ptt, view, session } = setup();
  fireEvent.pointerDown(ptt(), { button: 2, pointerId: 1 });
  view.rerender(<PushToTalk session={session as unknown as VoiceSession} busy recording={false} disabled={false} onBegin={onBegin} />);
  fireEvent.pointerDown(ptt(), { button: 0, pointerId: 1 });
  expect(onBegin).not.toHaveBeenCalled();
});

it('스페이스를 누르는 동안 녹음하고, 길게 눌러 되풀이되는 키는 무시한다', () => {
  const { session, onBegin, ptt } = setup();
  fireEvent.keyDown(ptt(), { key: ' ' });
  fireEvent.keyDown(ptt(), { key: ' ', repeat: true });
  expect(onBegin).toHaveBeenCalledTimes(1);
  fireEvent.keyUp(ptt(), { key: ' ' });
  expect(session.finish).toHaveBeenCalledTimes(1);
});

it('Esc나 창을 벗어나면 녹음을 취소한다', () => {
  const { session, ptt } = setup();
  fireEvent.pointerDown(ptt(), { button: 0, pointerId: 1 });
  fireEvent.keyDown(ptt(), { key: 'Escape' });
  expect(session.cancel).toHaveBeenCalledTimes(1);
  fireEvent.pointerDown(ptt(), { button: 0, pointerId: 1 });
  fireEvent(window, new Event('blur'));
  expect(session.cancel).toHaveBeenCalledTimes(2);
  expect(session.finish).not.toHaveBeenCalled();
});

it('취소 버튼은 녹음·처리 중에만 눌린다', () => {
  const { session, view, onBegin } = setup();
  const cancel = () => screen.getByRole('button', { name: '취소' }) as HTMLButtonElement;
  expect(cancel().disabled).toBe(true);
  view.rerender(<PushToTalk session={session as unknown as VoiceSession} busy recording disabled={false} onBegin={onBegin} />);
  fireEvent.click(cancel());
  expect(session.cancel).toHaveBeenCalled();
});

it('받을 수 없는 때는 누르고 말하기를 막는다', () => {
  const { ptt } = setup({ disabled: true });
  expect(ptt().disabled).toBe(true);
});

it('상시 듣기는 들은 문장을 바로 넘기고, 켜 있는 동안 누르고 말하기를 막는다', () => {
  const { onHeard, ptt } = setup();
  fireEvent.click(screen.getByRole('button', { name: '상시 듣기 켜기' }));
  expect(screen.getByText(/상시 듣는 중/)).toBeTruthy();
  expect(ptt().disabled).toBe(true);
  expect(recognitions).toHaveLength(1);
  expect(recognitions[0].lang).toBe('ko-KR');
  act(() => recognitions[0].hear('히트'));
  expect(onHeard).toHaveBeenCalledWith('히트');
  fireEvent.click(screen.getByRole('button', { name: '● 상시 듣기 끄기' }));
  expect(recognitions[0].abort).toHaveBeenCalled();
  expect(ptt().disabled).toBe(false);
});

it('받을 수 없는 때 들린 문장은 넘기지 않고 무시했다고 알린다', () => {
  const { onHeard } = setup({ disabled: true });
  fireEvent.click(screen.getByRole('button', { name: '상시 듣기 켜기' }));
  act(() => recognitions[0].hear('스탠드'));
  expect(onHeard).not.toHaveBeenCalled();
  expect(screen.getByText(/“스탠드” — 지금은 받을 수 없는 때라 적용하지 않았어요/)).toBeTruthy();
});

it('화면을 떠나면 상시 듣기를 끄고 이유를 보여준다', () => {
  setup();
  fireEvent.click(screen.getByRole('button', { name: '상시 듣기 켜기' }));
  vi.spyOn(document, 'hidden', 'get').mockReturnValue(true);
  act(() => { document.dispatchEvent(new Event('visibilitychange')); });
  expect(screen.getByText('화면을 떠나 상시 듣기를 껐어요.')).toBeTruthy();
  expect(screen.getByRole('button', { name: '상시 듣기 켜기' })).toBeTruthy();
});

it('실제 인식을 쓸 수 없으면 상시 듣기 버튼을 보이지 않는다', () => {
  setup({ canListen: false });
  expect(screen.queryByRole('button', { name: '상시 듣기 켜기' })).toBeNull();
});

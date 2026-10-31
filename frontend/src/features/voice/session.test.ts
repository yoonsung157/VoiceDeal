import { afterEach, expect, it, vi } from 'vitest';
import { VoiceSession } from './session';
import type { VoiceInput, VoiceResult, VoiceState } from './session';

function deferred<T>() { let resolve!: (value: T) => void; let reject!: (error: unknown) => void; const promise = new Promise<T>((yes, no) => { resolve = yes; reject = no; }); return { promise, resolve, reject }; }
function fixture() {
  const states: VoiceState[] = [];
  const session = new VoiceSession((state) => states.push(state));
  const result = deferred<VoiceResult>();
  const input: VoiceInput = { start: vi.fn(async (recording) => recording()), finish: vi.fn(() => result.promise), cancel: vi.fn() };
  return { states, session, input, result, last: () => states.at(-1)! };
}
afterEach(() => vi.useRealTimers());
it('버튼을 놓기 전에는 finish를 호출하지 않는다', async () => {
  const f = fixture(); await f.session.begin(() => f.input);
  expect(f.last().phase).toBe('recording'); expect(f.input.finish).not.toHaveBeenCalled();
  const finishing = f.session.finish(); f.result.resolve({ source: 'mock', transcript: '시험' }); await finishing;
  expect(f.last().phase).toBe('success'); expect(f.input.cancel).toHaveBeenCalled();
});
it('권한을 기다리다 놓으면 취소하고 늦은 녹음 시작을 무시한다', async () => {
  const f = fixture(); const ready = deferred<void>(); let onRecording!: () => void;
  f.input.start = vi.fn((recording) => { onRecording = recording; return ready.promise; });
  const beginning = f.session.begin(() => f.input); await f.session.finish();
  onRecording(); ready.resolve(); await beginning;
  expect(f.last().phase).toBe('canceled'); expect(f.input.finish).not.toHaveBeenCalled();
});
it('취소된 이전 결과가 새 결과를 덮어쓰지 않는다', async () => {
  const f = fixture(); await f.session.begin(() => f.input); const oldFinish = f.session.finish(); f.session.cancel();
  const next: VoiceInput = { start: async (recording) => recording(), finish: async () => ({ source: 'browser', transcript: '새 결과' }), cancel: vi.fn() };
  await f.session.begin(() => next); await f.session.finish();
  f.result.resolve({ source: 'mock', transcript: '이전 결과' }); await oldFinish;
  expect(f.last().result?.transcript).toBe('새 결과');
});
it('처리 중 중복 시작과 해제를 무시한다', async () => {
  const f = fixture(); await f.session.begin(() => f.input); const finishing = f.session.finish();
  const factory = vi.fn(() => f.input); await f.session.begin(factory); await f.session.finish();
  expect(factory).not.toHaveBeenCalled(); expect(f.input.finish).toHaveBeenCalledTimes(1);
  f.result.resolve({ source: 'mock', transcript: '시험' }); await finishing;
});
it('권한 거부를 설명하고 마이크 자원을 정리한다', async () => {
  const f = fixture(); f.input.start = async () => { throw new DOMException('denied', 'NotAllowedError'); };
  await f.session.begin(() => f.input); expect(f.last().message).toContain('권한'); expect(f.input.cancel).toHaveBeenCalled();
});
it('10초 녹음 제한과 처리 제한을 적용한다', async () => {
  vi.useFakeTimers(); const f = fixture(); await f.session.begin(() => f.input);
  await vi.advanceTimersByTimeAsync(10000); expect(f.last().phase).toBe('error'); expect(f.input.finish).not.toHaveBeenCalled();
  await f.session.begin(() => f.input); const finishing = f.session.finish();
  await vi.advanceTimersByTimeAsync(10000); expect(f.last().phase).toBe('error');
  f.result.resolve({ source: 'mock', transcript: '늦음' }); await finishing; expect(f.last().phase).toBe('error');
});
it('쉬는 중에 취소하면 상태를 바꾸지 않는다', async () => {
  const f = fixture(); f.session.cancel(); expect(f.states).toHaveLength(0);
  await f.session.begin(() => f.input); const finishing = f.session.finish();
  f.result.resolve({ source: 'mock', transcript: '시험' }); await finishing;
  const count = f.states.length; f.session.cancel();
  expect(f.states).toHaveLength(count); expect(f.last().phase).toBe('success');
});

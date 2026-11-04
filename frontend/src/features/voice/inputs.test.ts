import { afterEach, expect, it, vi } from 'vitest';
import { BrowserSpeechInput, RecorderMockInput, iosNeedsSafari, unsupportedVoiceText } from './inputs';
import type { BrowserRecognition } from './inputs';

afterEach(() => vi.unstubAllGlobals());
function microphone() {
  const track = { stop: vi.fn(), onended: null };
  const stream = { getTracks: () => [track] };
  vi.stubGlobal('navigator', { mediaDevices: { getUserMedia: vi.fn().mockResolvedValue(stream) } });
  return { track, stream };
}
class FakeRecorder {
  static last: FakeRecorder;
  static isTypeSupported() { return true; }
  state = 'inactive'; mimeType = 'audio/webm;codecs=opus';
  ondataavailable?: (event: { data: Blob }) => void; onstop?: () => void; onerror?: () => void;
  constructor() { FakeRecorder.last = this; }
  start() { this.state = 'recording'; }
  stop() { this.state = 'inactive'; }
}
it('권한 승인 전에 취소하면 나중에 받은 마이크도 종료한다', async () => {
  const { track, stream } = microphone(); let grant!: (stream: unknown) => void;
  vi.stubGlobal('navigator', { mediaDevices: { getUserMedia: () => new Promise((resolve) => { grant = resolve; }) } });
  vi.stubGlobal('MediaRecorder', FakeRecorder);
  const input = new RecorderMockInput(); const starting = input.start(vi.fn(), vi.fn());
  const rejected = expect(starting).rejects.toMatchObject({ name: 'AbortError' });
  input.cancel(); grant(stream); await rejected; expect(track.stop).toHaveBeenCalled();
});
it('마지막 dataavailable 뒤 stop 이벤트를 기다려 Blob을 완성한다', async () => {
  const { track } = microphone(); vi.stubGlobal('MediaRecorder', FakeRecorder);
  const input = new RecorderMockInput(); await input.start(vi.fn(), vi.fn());
  const finishing = input.finish(); const done = vi.fn(); void finishing.then(done);
  await Promise.resolve(); expect(done).not.toHaveBeenCalled(); expect(track.stop).toHaveBeenCalled();
  FakeRecorder.last.ondataavailable?.({ data: new Blob(['audio']) }); FakeRecorder.last.onstop?.();
  expect(await finishing).toMatchObject({ source: 'mock', bytes: 5, transcript: '뱅커에 500' });
});
it('빈 녹음은 가짜 성공 결과도 만들지 않는다', async () => {
  microphone(); vi.stubGlobal('MediaRecorder', FakeRecorder);
  const input = new RecorderMockInput(); await input.start(vi.fn(), vi.fn());
  const finishing = input.finish(); const rejected = expect(finishing).rejects.toThrow('비어');
  FakeRecorder.last.onstop?.(); await rejected;
});
class FakeRecognition implements BrowserRecognition {
  static last: FakeRecognition;
  lang = ''; continuous = false; interimResults = false;
  onstart: BrowserRecognition['onstart'] = null; onresult: BrowserRecognition['onresult'] = null;
  onerror: BrowserRecognition['onerror'] = null; onend: BrowserRecognition['onend'] = null;
  constructor() { FakeRecognition.last = this; }
  start() { this.onstart?.(); } stop = vi.fn(); abort = vi.fn();
}
it('놓은 뒤 잠깐 더 듣고 멈추며, 그 사이 취소하면 멈추지 않고 버린다', async () => {
  vi.useFakeTimers();
  try {
    const input = new BrowserSpeechInput(FakeRecognition, 400); await input.start(vi.fn(), vi.fn());
    const api = FakeRecognition.last;
    void input.finish().catch(() => {});
    vi.advanceTimersByTime(399); expect(api.stop).not.toHaveBeenCalled();
    vi.advanceTimersByTime(1); expect(api.stop).toHaveBeenCalledTimes(1);

    const other = new BrowserSpeechInput(FakeRecognition, 400); await other.start(vi.fn(), vi.fn());
    const canceled = FakeRecognition.last;
    void other.finish().catch(() => {}); other.cancel();
    vi.advanceTimersByTime(400);
    expect(canceled.stop).not.toHaveBeenCalled(); expect(canceled.abort).toHaveBeenCalled();
  } finally { vi.useRealTimers(); }
});
it('실제 인식 후보는 중간 결과를 제외하고 stop 이후 end에서만 반환한다', async () => {
  const input = new BrowserSpeechInput(FakeRecognition, 0); await input.start(vi.fn(), vi.fn());
  const api = FakeRecognition.last;
  expect(api.lang).toBe('ko-KR');
  api.onresult?.({ resultIndex: 0, results: { length: 2, 0: { isFinal: true, length: 1, 0: { transcript: '뱅커' } }, 1: { isFinal: false, length: 1, 0: { transcript: '미확정' } } } });
  expect(api.stop).not.toHaveBeenCalled();
  const finishing = input.finish(); const done = vi.fn(); void finishing.then(done);
  await Promise.resolve(); expect(done).not.toHaveBeenCalled(); api.onend?.();
  expect(await finishing).toEqual({ source: 'browser', transcript: '뱅커' });
});
it('실제 인식의 네트워크 오류를 전달한다', async () => {
  const failure = vi.fn(); const input = new BrowserSpeechInput(FakeRecognition); await input.start(vi.fn(), failure);
  const finishing = input.finish(); const rejected = expect(finishing).rejects.toThrow('네트워크');
  FakeRecognition.last.onerror?.({ error: 'network' }); await rejected; expect(failure).toHaveBeenCalled(); input.cancel();
});

const UA = {
  iphoneSafari: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1',
  iphoneChrome: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/131.0.6778.73 Mobile/15E148 Safari/604.1',
  iphoneNaver: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 NAVER(inapp; search; 2000; 12.10.3; 15)',
  iphoneKakao: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 KAKAOTALK 10.9.5',
  ipadSafariDesktop: 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Safari/605.1.15',
  androidChrome: 'Mozilla/5.0 (Linux; Android 14; SM-S921N) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36',
  pcChrome: 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36',
};

it('아이폰에서 Safari가 아닌 브라우저·앱 안 브라우저만 Safari로 안내한다', () => {
  expect(iosNeedsSafari(UA.iphoneChrome)).toBe(true);
  expect(iosNeedsSafari(UA.iphoneNaver)).toBe(true);
  expect(iosNeedsSafari(UA.iphoneKakao)).toBe(true);
  expect(iosNeedsSafari(UA.iphoneSafari)).toBe(false);
  expect(iosNeedsSafari(UA.ipadSafariDesktop)).toBe(false);
  expect(iosNeedsSafari(UA.androidChrome)).toBe(false);
  expect(iosNeedsSafari(UA.pcChrome)).toBe(false);
  expect(unsupportedVoiceText(UA.iphoneChrome)).toMatch(/Safari로 열어 주세요/);
  expect(unsupportedVoiceText(UA.pcChrome)).toMatch(/아이폰 Safari/);
});


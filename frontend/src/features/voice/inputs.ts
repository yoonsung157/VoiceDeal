import type { VoiceInput, VoiceResult } from './session';

const canceled = () => new DOMException('녹음을 취소했어요.', 'AbortError');

/** 실제로 녹음하되 인식 결과는 정해진 문장(transcript)으로 돌려주는 시험용 입력. */
export class RecorderMockInput implements VoiceInput {
  constructor(private readonly transcript = '뱅커에 500') {}
  private stream?: MediaStream;
  private recorder?: MediaRecorder;
  private chunks: Blob[] = [];
  private aborted = false;
  private stopping = false;
  private rejectFinish?: (error: unknown) => void;

  async start(onRecording: () => void, onError: (error: unknown) => void) {
    if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === 'undefined') {
      throw new Error('이 브라우저에서는 녹음을 지원하지 않아요. HTTPS 또는 localhost에서 확인해 주세요.');
    }
    const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    if (this.aborted) { stream.getTracks().forEach((track) => track.stop()); throw canceled(); }
    this.stream = stream;
    try {
      const mime = ['audio/webm;codecs=opus', 'audio/mp4', 'audio/webm'].find((type) => MediaRecorder.isTypeSupported(type));
      const recorder = new MediaRecorder(stream, mime ? { mimeType: mime } : undefined);
      this.recorder = recorder;
      recorder.ondataavailable = ({ data }) => { if (!this.aborted && data.size) this.chunks.push(data); };
      recorder.onerror = () => {
        const error = new Error('녹음 중 오류가 발생했어요.');
        this.rejectFinish?.(error);
        onError(error);
      };
      recorder.onstop = () => { if (!this.stopping && !this.aborted) onError(new Error('녹음이 예기치 않게 종료됐어요.')); };
      stream.getTracks().forEach((track) => {
        track.onended = () => { if (!this.stopping && !this.aborted) onError(new Error('마이크 연결이 끊어졌어요.')); };
      });
      recorder.start();
      onRecording();
    } catch (error) { this.cancel(); throw error; }
  }
  finish(): Promise<VoiceResult> {
    const recorder = this.recorder;
    if (!recorder || recorder.state !== 'recording' || this.aborted) return Promise.reject(canceled());
    this.stopping = true;
    return new Promise((resolve, reject) => {
      this.rejectFinish = reject;
      recorder.onstop = () => {
        this.releaseTracks();
        if (this.aborted) { reject(canceled()); return; }
        const blob = new Blob(this.chunks, { type: recorder.mimeType });
        this.chunks = [];
        if (!blob.size) { reject(new Error('녹음 데이터가 비어 있어요. 조금 더 길게 말해 주세요.')); return; }
        // Deliberately not speech recognition. Audio never leaves this browser.
        resolve({ source: 'mock', transcript: this.transcript, bytes: blob.size, mime: blob.type });
      };
      recorder.stop();
      this.releaseTracks();
    });
  }
  private releaseTracks() { this.stream?.getTracks().forEach((track) => track.stop()); this.stream = undefined; }
  cancel() {
    this.aborted = true;
    this.rejectFinish?.(canceled());
    if (this.recorder && this.recorder.state !== 'inactive') this.recorder.stop();
    this.releaseTracks();
    this.chunks = [];
  }
}

type RecognitionResult = { isFinal: boolean; length: number; [index: number]: { transcript: string } };
type RecognitionEvent = { resultIndex: number; results: { length: number; [index: number]: RecognitionResult } };
export interface BrowserRecognition {
  lang: string; continuous: boolean; interimResults: boolean;
  onstart: (() => void) | null;
  onresult: ((event: RecognitionEvent) => void) | null;
  onerror: ((event: { error: string }) => void) | null;
  onend: (() => void) | null;
  start(): void; stop(): void; abort(): void;
}
type RecognitionConstructor = new () => BrowserRecognition;
export function recognitionConstructor(): RecognitionConstructor | undefined {
  // 아이폰 Chrome은 인식 API가 있는데 눌러도 아무 반응 없이 멈춰서(2026-11-04 사용자 보고, Safari는 됨) 지원 안 함으로 본다.
  if (iosNeedsSafari()) return undefined;
  const browser = window as unknown as { SpeechRecognition?: RecognitionConstructor; webkitSpeechRecognition?: RecognitionConstructor };
  return browser.SpeechRecognition ?? browser.webkitSpeechRecognition;
}

// 아이폰의 다른 브라우저·앱 안 브라우저가 user agent에 남기는 표시. Chrome도 "Safari/"를 함께 적으므로 이 표시로 가린다.
const IOS_OTHER_BROWSER = /CriOS|FxiOS|EdgiOS|OPiOS|GSA\/|NAVER|KAKAOTALK|Line\/|Instagram|FBAN|FBAV|DaumApps|Whale|DuckDuckGo/i;

/**
 * 아이폰·아이팟·아이패드(모바일 표시)에서 Safari가 아닌 브라우저인지. 이런 브라우저는 음성 인식이 동작하지 않아 Safari로 안내한다.
 * 아이패드 Safari는 PC처럼 자신을 알려 여기 걸리지 않는다(그대로 인식 API를 쓴다).
 */
export function iosNeedsSafari(userAgent = typeof navigator === 'undefined' ? '' : navigator.userAgent): boolean {
  if (!/iPhone|iPod|iPad/.test(userAgent)) return false;
  return IOS_OTHER_BROWSER.test(userAgent) || !/Safari\//.test(userAgent);
}

/** 인식을 못 쓸 때 보여 줄 안내. 아이폰이면 Safari로 열라고 한다. */
export function unsupportedVoiceText(userAgent?: string): string {
  return iosNeedsSafari(userAgent)
    ? '아이폰에서는 Safari에서만 음성 인식이 돼요. Safari로 열어 주세요. 버튼으로는 계속할 수 있어요.'
    : '이 브라우저는 음성 인식을 지원하지 않아요. PC·안드로이드 Chrome이나 아이폰 Safari에서 써 주세요. 버튼으로는 계속할 수 있어요.';
}

// 버튼을 놓자마자 멈추면 마지막 말("500", "천")이 잘려서, 놓은 뒤 조금 더 듣고 멈춘다(2026-11-02 실제 마이크 시험).
export const TAIL_MS = 400;

export class BrowserSpeechInput implements VoiceInput {
  private recognition?: BrowserRecognition;
  private aborted = false;
  private finishing = false;
  private transcript = '';
  private tail?: ReturnType<typeof setTimeout>;
  private rejectStart?: (error: unknown) => void;
  private resolveFinish?: (result: VoiceResult) => void;
  private rejectFinish?: (error: unknown) => void;
  constructor(private Constructor = recognitionConstructor(), private tailMs = TAIL_MS) {}
  start(onRecording: () => void, onError: (error: unknown) => void): Promise<void> {
    return new Promise((resolve, reject) => {
      if (!this.Constructor) { reject(new Error('이 브라우저는 실제 음성인식을 지원하지 않아요. 녹음 시험 모드를 사용해 주세요.')); return; }
      this.rejectStart = reject;
      const recognition = new this.Constructor();
      this.recognition = recognition;
      recognition.lang = 'ko-KR';
      recognition.continuous = true;
      recognition.interimResults = false;
      recognition.onstart = () => { if (!this.aborted) { onRecording(); resolve(); } };
      recognition.onresult = (event) => {
        if (this.aborted) return;
        const parts: string[] = [];
        for (let i = 0; i < event.results.length; i++) {
          const result = event.results[i];
          if (result.isFinal && result.length) parts.push(result[0].transcript);
        }
        this.transcript = parts.join(' ').trim();
      };
      recognition.onerror = ({ error }) => {
        if (this.aborted) return;
        const messages: Record<string, string> = {
          'not-allowed': '음성인식 권한이 거부됐어요. 브라우저 권한을 확인해 주세요.',
          'service-not-allowed': '브라우저의 음성인식 서비스를 사용할 수 없어요.',
          'no-speech': '말소리를 인식하지 못했어요. 다시 말해 주세요.',
          'audio-capture': '마이크를 사용할 수 없어요.',
          network: '음성인식 서비스 연결에 실패했어요. 네트워크를 확인해 주세요.',
        };
        const failure = new Error(messages[error] ?? '브라우저 음성인식에 실패했어요.');
        reject(failure); this.rejectFinish?.(failure); onError(failure);
      };
      recognition.onend = () => {
        if (this.aborted) return;
        if (!this.finishing) { const failure = new Error('인식이 먼저 종료됐어요. 버튼을 놓고 다시 시도해 주세요.'); reject(failure); onError(failure); return; }
        if (!this.transcript) this.rejectFinish?.(new Error('인식된 문장이 없어요. 다시 말해 주세요.'));
        else this.resolveFinish?.({ source: 'browser', transcript: this.transcript });
      };
      recognition.start();
    });
  }
  finish(): Promise<VoiceResult> {
    if (!this.recognition || this.aborted) return Promise.reject(canceled());
    this.finishing = true;
    return new Promise((resolve, reject) => {
      this.resolveFinish = resolve; this.rejectFinish = reject;
      this.tail = setTimeout(() => { this.tail = undefined; this.recognition?.stop(); }, this.tailMs);
    });
  }
  cancel() {
    this.aborted = true;
    clearTimeout(this.tail); this.tail = undefined;
    this.rejectStart?.(canceled()); this.rejectFinish?.(canceled());
    if (this.recognition) {
      this.recognition.onstart = null; this.recognition.onresult = null;
      this.recognition.onerror = null; this.recognition.onend = null;
      this.recognition.abort();
    }
  }
}

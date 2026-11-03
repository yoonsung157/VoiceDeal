import { recognitionConstructor } from './inputs';
import type { BrowserRecognition } from './inputs';

/**
 * 상시 듣기(2026-11-03 사용자 지시 "눌러서 말하기 말고 상시 말하기 버튼도 만들자").
 * 켜 두면 브라우저 인식을 계속 돌려, 한 문장이 끝날 때마다(isFinal) 누르고 말하기와 같은 처리로 바로 넘긴다.
 * 브라우저는 조용하거나 1분쯤 지나면 인식을 스스로 끝내므로 꺼질 때까지 다시 시작한다.
 * 사용자 결정: 화면을 떠나거나(PushToTalk가 끔) 5분 동안 들린 문장이 없으면 꺼진다.
 */
export const IDLE_MS = 5 * 60_000;
const RESTART_MS = 250;
// 시작하자마자 끝나기를 이만큼 거듭하면 인식이 안 되는 상태로 보고 끈다(무한 재시작 방지).
const QUICK_END_MS = 1000;
const MAX_QUICK_ENDS = 5;

export type ListenState = { on: boolean; message?: string };

const FATAL: Record<string, string> = {
  'not-allowed': '마이크 권한이 거부돼 상시 듣기를 껐어요. 브라우저 권한을 확인해 주세요.',
  'service-not-allowed': '브라우저의 음성인식 서비스를 쓸 수 없어 상시 듣기를 껐어요.',
  'audio-capture': '마이크를 쓸 수 없어 상시 듣기를 껐어요.',
};

export class ContinuousListener {
  private recognition?: BrowserRecognition;
  private on = false;
  private idle?: ReturnType<typeof setTimeout>;
  private restart?: ReturnType<typeof setTimeout>;
  private startedAt = 0;
  private quickEnds = 0;

  constructor(
    private readonly onHeard: (transcript: string) => void,
    private readonly onState: (state: ListenState) => void,
    private readonly Constructor: ReturnType<typeof recognitionConstructor> | null = recognitionConstructor(),
    private readonly idleMs = IDLE_MS,
  ) {}

  get listening() { return this.on; }

  start() {
    if (this.on) return;
    if (!this.Constructor) { this.onState({ on: false, message: '이 브라우저는 음성 인식을 지원하지 않아요.' }); return; }
    this.on = true;
    this.quickEnds = 0;
    this.resetIdle();
    this.onState({ on: true });
    this.open();
  }

  stop(message?: string) {
    if (!this.on) return;
    this.on = false;
    clearTimeout(this.idle); clearTimeout(this.restart);
    this.close();
    this.onState({ on: false, message });
  }

  private open() {
    const recognition = new this.Constructor!();
    this.recognition = recognition;
    recognition.lang = 'ko-KR';
    recognition.continuous = true;
    recognition.interimResults = false;
    recognition.onstart = () => { this.startedAt = Date.now(); };
    recognition.onresult = (event) => {
      for (let i = event.resultIndex; i < event.results.length; i++) {
        const result = event.results[i];
        const transcript = result.isFinal && result.length ? result[0].transcript.trim() : '';
        if (!transcript) continue;
        this.quickEnds = 0;
        this.resetIdle();
        this.onHeard(transcript);
        if (!this.on) return;
      }
    };
    recognition.onerror = ({ error }) => {
      if (FATAL[error]) this.stop(FATAL[error]);
      // no-speech·network·aborted는 끝난 뒤 다시 시작한다.
    };
    recognition.onend = () => {
      if (!this.on) return;
      this.quickEnds = Date.now() - this.startedAt < QUICK_END_MS ? this.quickEnds + 1 : 0;
      if (this.quickEnds >= MAX_QUICK_ENDS) { this.stop('음성 인식이 자꾸 끊겨 상시 듣기를 껐어요. 잠시 뒤 다시 켜 주세요.'); return; }
      this.close();
      this.restart = setTimeout(() => { if (this.on) this.open(); }, RESTART_MS);
    };
    try { recognition.start(); } catch { this.stop('음성 인식을 시작하지 못했어요.'); }
  }

  private close() {
    const recognition = this.recognition;
    this.recognition = undefined;
    if (!recognition) return;
    recognition.onstart = null; recognition.onresult = null; recognition.onerror = null; recognition.onend = null;
    try { recognition.abort(); } catch { /* 이미 끝난 인식 */ }
  }

  private resetIdle() {
    clearTimeout(this.idle);
    this.idle = setTimeout(() => this.stop('5분 동안 말이 없어 상시 듣기를 껐어요.'), this.idleMs);
  }
}

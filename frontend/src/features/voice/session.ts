export type VoicePhase = 'idle' | 'permission' | 'recording' | 'processing' | 'success' | 'error' | 'canceled';
export type VoiceResult = {
  source: 'mock' | 'browser';
  transcript: string;
  bytes?: number;
  mime?: string;
};
export type VoiceState = { phase: VoicePhase; message?: string; result?: VoiceResult; latencyMs?: number };
export interface VoiceInput {
  start(onRecording: () => void, onError: (error: unknown) => void): Promise<void>;
  finish(): Promise<VoiceResult>;
  cancel(): void;
}

export function voiceError(error: unknown): string {
  const name = error instanceof Error ? error.name : '';
  if (name === 'NotAllowedError' || name === 'SecurityError') return '마이크 권한이 거부됐어요. 브라우저 권한 설정을 확인해 주세요.';
  if (name === 'NotFoundError') return '사용할 수 있는 마이크를 찾지 못했어요.';
  if (name === 'NotReadableError') return '마이크를 사용할 수 없어요. 다른 앱의 사용 여부를 확인해 주세요.';
  return error instanceof Error ? error.message : '음성을 처리하지 못했어요. 다시 시도해 주세요.';
}

// Every press gets a new generation. Cancel invalidates even providers that ignore abort.
export class VoiceSession {
  private generation = 0;
  private input?: VoiceInput;
  private timer?: ReturnType<typeof setTimeout>;
  private state: VoiceState = { phase: 'idle' };
  constructor(private publish: (state: VoiceState) => void) {}
  private update(state: VoiceState) { this.state = state; this.publish(state); }
  private clearTimer() { clearTimeout(this.timer); }
  private fail(error: unknown) {
    this.generation++;
    this.clearTimer();
    this.input?.cancel();
    this.input = undefined;
    this.update({ phase: 'error', message: voiceError(error) });
  }
  async begin(factory: () => VoiceInput) {
    if (['permission', 'recording', 'processing'].includes(this.state.phase)) return;
    const generation = ++this.generation;
    this.update({ phase: 'permission' });
    this.timer = setTimeout(() => this.fail(new Error('권한 요청 시간이 초과됐어요. 다시 눌러 주세요.')), 15000);
    try {
      const input = factory();
      this.input = input;
      await input.start(() => {
        if (generation !== this.generation) return;
        this.clearTimer();
        this.update({ phase: 'recording' });
        this.timer = setTimeout(() => this.fail(new Error('최대 녹음 시간 10초를 초과해 취소했어요. 짧게 다시 말해 주세요.')), 10000);
      }, (error) => { if (generation === this.generation) this.fail(error); });
    } catch (error) { if (generation === this.generation) this.fail(error); }
  }
  async finish() {
    if (this.state.phase === 'permission') { this.cancel(); return; }
    if (this.state.phase !== 'recording' || !this.input) return;
    this.clearTimer();
    const generation = this.generation;
    const releasedAt = performance.now();
    this.update({ phase: 'processing' });
    this.timer = setTimeout(() => this.fail(new Error('음성 처리 시간이 초과됐어요. 다시 시도해 주세요.')), 10000);
    try {
      const result = await this.input.finish();
      if (generation !== this.generation) return;
      this.clearTimer();
      this.input.cancel();
      this.input = undefined;
      this.update({ phase: 'success', result, latencyMs: Math.round(performance.now() - releasedAt) });
    } catch (error) { if (generation === this.generation) this.fail(error); }
  }
  cancel() {
    const active = ['permission', 'recording', 'processing'].includes(this.state.phase);
    this.generation++;
    this.clearTimer();
    this.input?.cancel();
    this.input = undefined;
    // 쉬는 중이면 취소할 것이 없으므로 지난 결과·안내를 그대로 둔다.
    if (active) this.update({ phase: 'canceled', message: '취소했어요. 결과는 적용되지 않아요.' });
  }
}

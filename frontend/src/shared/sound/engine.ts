import { browserStorage } from '../storage';
import type { Storage } from '../storage';
import { RECIPES } from './recipes';
import type { Part, Recipe, SoundName } from './recipes';
import { MUSIC, MUSIC_GAIN } from './music';
import type { MusicTheme } from './music';
import { readSoundSettings, writeSoundSettings } from './settings';
import type { SoundSettings } from './settings';

/** 합성한 소리를 실제로 내는 쪽. 기본은 Web Audio, 테스트는 가짜로 바꾼다. */
export interface SoundOutput { ready(): boolean; unlock(): void; render(parts: Part[], gain: number): void }

/** 같은 소리가 이 안에 다시 오면 하나로 친다(칩을 빨리 여러 번 눌러도 뭉개지지 않게). */
export const REPEAT_MS = 80;
/** 상시 듣기 중에는 효과음을 이만큼으로 줄인다(마이크에 덜 들어가게). */
export const LISTENING_GAIN = 0.5;

/**
 * 모든 화면이 함께 쓰는 소리 장치. 설정을 저장하고, 재생 조건을 한곳에서 정한다:
 * 꺼져 있거나 그 종류가 꺼졌으면 안 냄, 누르고 말하기가 듣는 동안은 음성 신호 말고는 안 냄(마이크에 들어가 명령을 잘못 알아듣지 않게),
 * 상시 듣기 중에는 효과음을 절반으로, 탭이 가려져 있으면 알림음만, 같은 소리는 REPEAT_MS 안에 한 번.
 */
export class SoundEngine {
  private settings: SoundSettings;
  private listeners = new Set<(settings: SoundSettings) => void>();
  private voiceHolds = 0;
  private listening = false;
  private lastPlayed = new Map<SoundName, number>();

  constructor(
    private readonly output: SoundOutput,
    private readonly storage: Storage = browserStorage,
    private readonly now: () => number = () => performance.now(),
    private readonly hidden: () => boolean = () => typeof document !== 'undefined' && document.hidden,
  ) {
    this.settings = readSoundSettings(storage);
  }

  get current() { return this.settings; }

  update(change: Partial<SoundSettings>) {
    this.settings = { ...this.settings, ...change };
    writeSoundSettings(this.storage, this.settings);
    this.listeners.forEach((listener) => listener(this.settings));
  }

  subscribe(listener: (settings: SoundSettings) => void): () => void {
    this.listeners.add(listener);
    return () => { this.listeners.delete(listener); };
  }

  /** 누르고 말하기가 듣는 동안 부른다. 돌려준 함수를 부르면 풀린다(여러 번 불러도 한 번). */
  holdForVoice(): () => void {
    this.voiceHolds++;
    let released = false;
    return () => { if (released) return; released = true; this.voiceHolds--; };
  }

  setListening(on: boolean) { this.listening = on; }

  private musicTheme: MusicTheme | null = null;
  private musicTimer: ReturnType<typeof setInterval> | null = null;
  private musicBar = 0;

  /**
   * 배경음(화면마다 다른 테마, 없으면 null). 마디마다 화음 하나를 낸다. 켜 둔 경우에만 들리고(기본 끔),
   * 음성 인식이 듣는 동안(누르고 말하기·상시 듣기)과 탭이 가려진 동안은 쉰다.
   */
  setMusic(theme: MusicTheme | null) {
    if (theme === this.musicTheme) return;
    this.musicTheme = theme;
    this.musicBar = 0;
    if (this.musicTimer !== null) clearInterval(this.musicTimer);
    this.musicTimer = null;
    if (!theme) return;
    this.musicTimer = setInterval(() => this.playBar(), MUSIC[theme].barMs);
    this.playBar();
  }

  /** 지금 마디를 냈으면 true. */
  playBar(): boolean {
    const theme = this.musicTheme;
    const s = this.settings;
    if (!theme || !s.on || !s.music || s.volume <= 0 || this.hidden() || this.voiceHolds > 0 || this.listening || !this.output.ready()) return false;
    this.output.render(MUSIC[theme].bar(this.musicBar++), s.volume * MUSIC_GAIN);
    return true;
  }

  /** 소리를 냈으면 true. level은 칩 단계 등 소리마다 쓰는 값. */
  play(name: SoundName, level = 0): boolean {
    // 지금은 알림음이 없어도(5단계 포커 차례에 추가) 종류 검사는 넓은 타입으로 한다.
    const recipe: Recipe = RECIPES[name];
    const s = this.settings;
    if (!s.on || s.volume <= 0) return false;
    if (recipe.category === 'alert' ? !s.alerts : !s.effects) return false;
    if (recipe.category !== 'alert' && this.hidden()) return false;
    if (recipe.category === 'effect' && this.voiceHolds > 0) return false;
    const at = this.now();
    const last = this.lastPlayed.get(name);
    if (last !== undefined && at - last < REPEAT_MS) return false;
    if (!this.output.ready()) return false;
    this.lastPlayed.set(name, at);
    const gain = s.volume * (recipe.category === 'effect' && this.listening ? LISTENING_GAIN : 1);
    this.output.render(recipe.parts(level), gain);
    return true;
  }

  /**
   * 브라우저는 사용자가 누르기 전에는 소리를 막는다. 첫 누름·키 입력 때 소리 장치를 켠다.
   * 앱에서 한 번만 부르면 되고, 돌려준 함수로 듣기를 그만둔다.
   */
  attach(target: Pick<Window, 'addEventListener' | 'removeEventListener'> = window): () => void {
    const unlock = () => this.output.unlock();
    target.addEventListener('pointerdown', unlock, true);
    target.addEventListener('keydown', unlock, true);
    return () => { target.removeEventListener('pointerdown', unlock, true); target.removeEventListener('keydown', unlock, true); };
  }
}

/** Web Audio로 합성해 낸다. 소리 장치는 첫 누름 때 만들고, 브라우저가 멈춰 두었으면 다시 켠다. */
export class WebAudioOutput implements SoundOutput {
  private context?: AudioContext;
  private noiseBuffer?: AudioBuffer;

  ready() { return this.context?.state === 'running'; }

  unlock() {
    const Context = typeof window === 'undefined' ? undefined
      : window.AudioContext ?? (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
    if (!Context) return;
    try {
      this.context ??= new Context();
      if (this.context.state === 'suspended') void this.context.resume();
    } catch { /* 소리 없이 계속한다 */ }
  }

  render(parts: Part[], gain: number) {
    const ctx = this.context;
    if (!ctx) return;
    const start = ctx.currentTime + 0.005;
    for (const part of parts) {
      const at = start + part.t;
      const env = ctx.createGain();
      // 딸깍거리지 않게 아주 짧게 올렸다가 지수로 줄인다.
      env.gain.setValueAtTime(0.0001, at);
      env.gain.exponentialRampToValueAtTime(Math.max(0.0001, part.g * gain), at + 0.005);
      env.gain.exponentialRampToValueAtTime(0.0001, at + part.d);
      env.connect(ctx.destination);
      if (part.kind === 'tone') {
        const osc = ctx.createOscillator();
        osc.type = part.wave;
        osc.frequency.setValueAtTime(part.f, at);
        if (part.to) osc.frequency.exponentialRampToValueAtTime(part.to, at + part.d);
        osc.connect(env);
        osc.start(at); osc.stop(at + part.d + 0.02);
      } else {
        const src = ctx.createBufferSource();
        src.buffer = this.noise(ctx);
        const band = ctx.createBiquadFilter();
        band.type = 'bandpass'; band.frequency.value = part.band; band.Q.value = 1.2;
        src.connect(band); band.connect(env);
        src.start(at); src.stop(at + part.d + 0.02);
      }
    }
  }

  private noise(ctx: AudioContext) {
    if (!this.noiseBuffer) {
      const buffer = ctx.createBuffer(1, Math.floor(ctx.sampleRate * 0.25), ctx.sampleRate);
      const data = buffer.getChannelData(0);
      for (let i = 0; i < data.length; i++) data[i] = Math.random() * 2 - 1;
      this.noiseBuffer = buffer;
    }
    return this.noiseBuffer;
  }
}

/** 앱 전체가 쓰는 소리 장치. */
export const sound = new SoundEngine(new WebAudioOutput());
export const playSound = (name: SoundName, level?: number) => sound.play(name, level);

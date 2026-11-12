import { browserStorage } from '../../shared/storage';
import type { Storage } from '../../shared/storage';

/**
 * "음성 계속 켜두기" 설정과 마이크 주인 정하기(2026-11-12 사용자 지시 "옵션에 계속 음성인식을 켜두는거도 추가하자").
 * 브라우저 음성 인식은 한 번에 하나만 돌 수 있다. 게임 화면에서는 그 게임의 음성 칸이 듣고(게임 명령 + 이동 명령),
 * 게임 음성 칸이 없는 화면(로비·상점 등)에서는 상단의 음성 버튼(VoiceNav)이 듣는다.
 */
export const ALWAYS_ON_KEY = 'voicedeal:voice-always-on';

type Listener = () => void;

export class VoiceSettings {
  private listeners = new Set<Listener>();
  private gameVoices = 0;
  constructor(private readonly storage: Storage = browserStorage) {}

  get alwaysOn(): boolean { return this.storage.get(ALWAYS_ON_KEY) === '1'; }
  setAlwaysOn(on: boolean) {
    if (on) this.storage.set(ALWAYS_ON_KEY, '1'); else this.storage.remove(ALWAYS_ON_KEY);
    this.emit();
  }
  /** 게임 음성 칸이 화면에 있는지. 있으면 상단 음성 버튼은 계속 듣기를 쉰다. */
  get gameVoiceActive(): boolean { return this.gameVoices > 0; }
  /** 게임 음성 칸이 붙을 때 부른다. 돌려준 함수로 뗀다. */
  claimGameVoice(): () => void {
    this.gameVoices++;
    this.emit();
    let released = false;
    return () => { if (released) return; released = true; this.gameVoices--; this.emit(); };
  }
  subscribe(listener: Listener): () => void {
    this.listeners.add(listener);
    return () => { this.listeners.delete(listener); };
  }
  private emit() { this.listeners.forEach((listener) => listener()); }
}

export const voiceSettings = new VoiceSettings();

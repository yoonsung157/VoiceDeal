import { useSyncExternalStore } from 'react';
import { browserStorage } from './storage';
import type { Storage } from './storage';

/**
 * ⚙ 설정의 "연출 속도"(2026-11-12 사용자 결정: 1인 카드 게임만, 보통·빠르게·즉시).
 * 블랙잭·얼티밋 홀덤·비디오 포커·스퀴즈(바카라·드래곤 타이거)의 카드 공개 간격과 결과를 보여 주기 전 기다림에 곱한다.
 * 보통은 지금 그대로, 빠르게는 절반, 즉시는 기다리지 않고 뒤집기 애니메이션도 끈다(styles.css의 [data-reveal]).
 * 서버가 판 시간을 정하는 공유 테이블·크래시·경주와 포커 방은 바꾸지 않는다. 스퀴즈의 직접 조이기도 그대로다.
 */
export type RevealSpeed = 'normal' | 'fast' | 'instant';
export const REVEAL_SPEED_KEY = 'voicedeal:reveal-speed';
export const REVEAL_SPEEDS: { value: RevealSpeed; label: string }[] = [
  { value: 'normal', label: '보통' },
  { value: 'fast', label: '빠르게' },
  { value: 'instant', label: '즉시' },
];
const FACTOR: Record<RevealSpeed, number> = { normal: 1, fast: 0.5, instant: 0 };

type Listener = () => void;

export class RevealSettings {
  private listeners = new Set<Listener>();
  constructor(private readonly storage: Storage = browserStorage) {}

  get speed(): RevealSpeed {
    const saved = this.storage.get(REVEAL_SPEED_KEY);
    return saved === 'fast' || saved === 'instant' ? saved : 'normal';
  }
  setSpeed(speed: RevealSpeed) {
    if (speed === 'normal') this.storage.remove(REVEAL_SPEED_KEY); else this.storage.set(REVEAL_SPEED_KEY, speed);
    this.listeners.forEach((listener) => listener());
  }
  /** 연출 시간(ms)을 지금 속도에 맞춘다. */
  ms(ms: number): number { return Math.round(ms * FACTOR[this.speed]); }
  subscribe(listener: Listener): () => void {
    this.listeners.add(listener);
    return () => { this.listeners.delete(listener); };
  }
}

export const revealSettings = new RevealSettings();

/** 연출 시간(ms)을 지금 속도에 맞춘다. 타이머를 거는 순간의 설정을 쓴다. */
export const revealMs = (ms: number) => revealSettings.ms(ms);

/** 지금 연출 속도. 게임 화면 바깥 요소에 data-reveal로 붙여 CSS 애니메이션 길이를 맞춘다. */
export function useRevealSpeed(settings: RevealSettings = revealSettings): RevealSpeed {
  return useSyncExternalStore((cb) => settings.subscribe(cb), () => settings.speed);
}

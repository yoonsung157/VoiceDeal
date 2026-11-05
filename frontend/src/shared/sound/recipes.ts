/**
 * 효과음 정의. 파일 없이 Web Audio로 합성한다(2026-11-05 사용자 결정 "무료만", 첫 화면을 무겁게 하지 않음).
 * tone은 음(주파수 f에서 to로 미끄러짐), noise는 잡음(칩·동전의 "착" 소리). t·d는 초, g는 0~1 크기.
 */
export type Wave = 'sine' | 'triangle' | 'square' | 'sawtooth';
export type Part =
  | { kind: 'tone'; f: number; to?: number; t: number; d: number; g: number; wave: Wave }
  | { kind: 'noise'; t: number; d: number; g: number; band: number };

/** effect: 게임 효과음, voice: 음성 기능 신호(음성 인식 중에도 남), alert: 알림음(화면이 가려져도 남). */
export type SoundCategory = 'effect' | 'voice' | 'alert';
export interface Recipe { category: SoundCategory; parts: (level: number) => Part[] }

const tone = (f: number, t: number, d: number, g: number, wave: Wave = 'sine', to?: number): Part => ({ kind: 'tone', f, to, t, d, g, wave });
const noise = (t: number, d: number, g: number, band: number): Part => ({ kind: 'noise', t, d, g, band });

// 칩 단계(0: 100·500, 1: 1K·5K, 2: 10K, 3: 50K 이상). 큰 칩일수록 낮고 묵직하다.
const CHIP_BAND = [5200, 4200, 3300, 2500];
const CHIP_CLICK = [2600, 2200, 1800, 1400];
const chip = (level: number, t = 0, g = 1): Part[] => {
  const i = Math.min(3, Math.max(0, Math.round(level)));
  return [noise(t, 0.05, 0.5 * g, CHIP_BAND[i]), tone(CHIP_CLICK[i], t, 0.045, 0.22 * g, 'triangle', CHIP_CLICK[i] * 0.8)];
};
const coins = (count: number, from = 0, gap = 0.07, g = 0.8): Part[] =>
  Array.from({ length: count }, (_, i) => chip(i % 2, from + i * gap, g * (1 - i / (count * 1.6)))).flat();

export const RECIPES = {
  /** 게임 조작 버튼을 누름. */
  tap: { category: 'effect', parts: () => [tone(1200, 0, 0.04, 0.12, 'sine', 900)] },
  /** 칩 하나 올리기(level = 칩 단계). */
  chip: { category: 'effect', parts: (level) => chip(level) },
  /** 서버가 요청을 거절함(잔액 부족·마감 등). 낮은 두 음. */
  rejected: { category: 'effect', parts: () => [tone(330, 0, 0.11, 0.18, 'triangle'), tone(220, 0.12, 0.16, 0.18, 'triangle')] },
  /** 칩을 받음(이김·원금 반환·환불). 결과 연출이 끝나 상단 잔액이 오를 때. */
  payout: { category: 'effect', parts: () => coins(6) },
  /** 크게 받음. 짧은 팡파레와 동전. */
  bigWin: { category: 'effect', parts: () => [
    tone(523, 0, 0.14, 0.2, 'triangle'), tone(659, 0.12, 0.14, 0.2, 'triangle'), tone(784, 0.24, 0.14, 0.2, 'triangle'),
    tone(1047, 0.36, 0.5, 0.22, 'triangle'), ...coins(10, 0.4, 0.06, 0.7)] },
  /** 무료 충전. 동전 쏟아짐과 "띵". */
  topUp: { category: 'effect', parts: () => [...coins(8, 0, 0.05, 0.7), tone(1568, 0.42, 0.45, 0.16, 'sine')] },
  /** 음성: 듣기 시작(올라가는 삑)·끝(내려가는 삑)·적용함(딩)·적용 안 함(뚝). */
  voiceStart: { category: 'voice', parts: () => [tone(660, 0, 0.08, 0.14, 'sine', 990)] },
  voiceEnd: { category: 'voice', parts: () => [tone(990, 0, 0.08, 0.14, 'sine', 660)] },
  voiceOk: { category: 'voice', parts: () => [tone(1318, 0, 0.16, 0.14, 'sine')] },
  voiceFail: { category: 'voice', parts: () => [tone(200, 0, 0.14, 0.16, 'triangle')] },
  /** 상시 듣기 켬(두 음 올라감)·끔(두 음 내려감). */
  listenOn: { category: 'voice', parts: () => [tone(660, 0, 0.08, 0.13, 'sine'), tone(990, 0.09, 0.1, 0.13, 'sine')] },
  listenOff: { category: 'voice', parts: () => [tone(990, 0, 0.08, 0.13, 'sine'), tone(660, 0.09, 0.1, 0.13, 'sine')] },
} satisfies Record<string, Recipe>;

export type SoundName = keyof typeof RECIPES;

/** 칩 금액을 소리 단계로. */
export const chipLevel = (value: number) => value >= 50_000 ? 3 : value >= 10_000 ? 2 : value >= 1_000 ? 1 : 0;

/** 받은 칩이 이만큼 이상이면 큰 이김 소리. */
export const BIG_WIN = 100_000;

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

  // ── 공통 진행 ──
  /** 베팅이 서버에 접수됨(칩을 앞으로 미는 "탁" + 딸깍). */
  betPlaced: { category: 'effect', parts: () => [noise(0, 0.09, 0.45, 1800), tone(180, 0, 0.08, 0.2, 'triangle'), tone(2400, 0.07, 0.03, 0.08, 'sine')] },
  /** 짐. 짧고 부드러운 내려가는 두 음(아주 작게). */
  lose: { category: 'effect', parts: () => [tone(392, 0, 0.16, 0.1, 'triangle'), tone(311, 0.15, 0.26, 0.1, 'triangle')] },
  /** 새 판·결과 알림 벨. */
  bell: { category: 'effect', parts: () => [tone(1760, 0, 0.6, 0.12, 'sine'), tone(3520, 0, 0.3, 0.04, 'sine'), tone(2637, 0.01, 0.45, 0.05, 'sine')] },
  /** 남은 시간 똑딱(level 1이면 급한 소리). */
  tick: { category: 'effect', parts: (level) => [tone(level ? 1500 : 1000, 0, 0.03, level ? 0.14 : 0.09, 'square')] },
  /** 베팅 마감(유리판 닫히는 "탁"). */
  closed: { category: 'effect', parts: () => [noise(0, 0.12, 0.4, 700), tone(160, 0, 0.12, 0.2, 'triangle')] },
  /** 종이 넘기는 소리(도움말 열기·닫기). */
  page: { category: 'effect', parts: () => [noise(0, 0.12, 0.25, 3500), noise(0.06, 0.08, 0.15, 2500)] },

  // ── 카드 ──
  /** 카드 한 장 나눠 줌(슈에서 미끄러지는 "슥"). */
  cardDeal: { category: 'effect', parts: () => [noise(0, 0.09, 0.35, 3000), noise(0.03, 0.05, 0.2, 1800)] },
  /** 카드 뒤집기("착"). */
  cardFlip: { category: 'effect', parts: () => [noise(0, 0.045, 0.45, 4500), tone(900, 0, 0.03, 0.08, 'triangle', 600)] },
  /** 무게 있는 뒤집기(딜러 홀 카드·스퀴즈 마지막 카드). */
  cardHeavy: { category: 'effect', parts: () => [noise(0, 0.06, 0.55, 3800), tone(140, 0, 0.12, 0.22, 'sine', 90)] },
  /** 카드 섞기(새 슈·새 판). */
  shuffle: { category: 'effect', parts: () => Array.from({ length: 9 }, (_, i) => noise(i * 0.09, 0.06, 0.25, 2500 + (i % 3) * 600)) },
  /** 카드 던지기(폴드·다이·버리기). */
  fold: { category: 'effect', parts: () => [noise(0, 0.16, 0.3, 2200), noise(0.04, 0.1, 0.18, 1200)] },
  /** 테이블 두드림(스탠드·체크). */
  knock: { category: 'effect', parts: () => [tone(130, 0, 0.07, 0.3, 'sine', 90), noise(0, 0.03, 0.2, 500)] },
  /** 블랙잭·로열 같은 특별한 이김(밝은 아르페지오). */
  special: { category: 'effect', parts: () => [tone(784, 0, 0.12, 0.18, 'triangle'), tone(988, 0.1, 0.12, 0.18, 'triangle'), tone(1175, 0.2, 0.12, 0.18, 'triangle'), tone(1568, 0.3, 0.55, 0.2, 'triangle')] },
  /** 버스트(부서지는 소리 짧게). */
  bust: { category: 'effect', parts: () => [noise(0, 0.25, 0.4, 1400), tone(150, 0, 0.25, 0.2, 'sawtooth', 70)] },
  /** 고르기 켬(높은 딸깍)·끔(낮은 딸깍). */
  select: { category: 'effect', parts: () => [tone(1800, 0, 0.03, 0.1, 'square')] },
  deselect: { category: 'effect', parts: () => [tone(1100, 0, 0.03, 0.1, 'square')] },
  /** 카드를 끌며 조이는 소리(종이 문지름, 아주 작게). */
  rub: { category: 'effect', parts: () => [noise(0, 0.08, 0.12, 2800)] },
  /** 조이는 중 한 단계 더 열림(긴장감 있는 낮은 "둥"). */
  tension: { category: 'effect', parts: () => [tone(110, 0, 0.3, 0.22, 'sine', 98), tone(220, 0, 0.18, 0.06, 'sine')] },
  /** 칩 더미를 미는 소리(올인·큰 레이즈·더블다운). */
  chipStack: { category: 'effect', parts: (level) => [...coins(4 + Math.min(3, level) * 2, 0, 0.035, 0.6), tone(110, 0, 0.2, level ? 0.2 : 0.1, 'sine')] },

  // ── 머신·테이블 ──
  /** 레버 당김(슬롯 스핀). */
  lever: { category: 'effect', parts: () => [noise(0, 0.06, 0.45, 900), tone(300, 0.02, 0.12, 0.18, 'square', 180)] },
  /** 릴 하나 멈춤("탁"). */
  reelStop: { category: 'effect', parts: () => [tone(520, 0, 0.05, 0.18, 'square', 400), noise(0, 0.04, 0.3, 1500)] },
  /** 마지막 릴 긴장음(올라가는 소리). */
  reelTension: { category: 'effect', parts: () => [tone(400, 0, 0.7, 0.08, 'sawtooth', 900)] },
  /** 한 줄 당첨("띠링"). */
  lineWin: { category: 'effect', parts: () => [tone(1568, 0, 0.12, 0.14, 'sine'), tone(2093, 0.1, 0.25, 0.14, 'sine')] },
  /** 잭팟(벨 + 동전). */
  jackpot: { category: 'effect', parts: () => [tone(1047, 0, 0.2, 0.18, 'square'), tone(1319, 0.15, 0.2, 0.18, 'square'), tone(1568, 0.3, 0.2, 0.18, 'square'),
    tone(2093, 0.45, 0.6, 0.18, 'square'), ...coins(12, 0.5, 0.06, 0.7)] },
  /** 룰렛 공 구름(점점 느려지는 딸깍, 1.4초). */
  wheelSpin: { category: 'effect', parts: () => Array.from({ length: 16 }, (_, i) => tone(2200 - i * 40, 0.04 * i + 0.0028 * i * i, 0.02, 0.08, 'triangle')) },
  /** 공이 칸에 떨어짐("따닥 딱"). */
  ballDrop: { category: 'effect', parts: () => [tone(2600, 0, 0.02, 0.15, 'triangle'), tone(2400, 0.08, 0.02, 0.12, 'triangle'), tone(2200, 0.22, 0.04, 0.16, 'triangle')] },
  /** 주사위 컵 흔들기(달그락 0.9초). */
  diceShake: { category: 'effect', parts: () => Array.from({ length: 12 }, (_, i) => noise(i * 0.075, 0.04, 0.3, 1800 + (i % 4) * 400)) },
  /** 주사위 세 개 멈춤("탁" 3번). */
  diceLand: { category: 'effect', parts: () => [0, 0.09, 0.2].map((t) => noise(t, 0.04, 0.45, 1200)) },
  /** 트리플("징"). */
  triple: { category: 'effect', parts: () => [tone(880, 0, 0.8, 0.14, 'sine'), tone(1320, 0, 0.8, 0.1, 'sine'), tone(1760, 0.02, 0.6, 0.06, 'sine')] },
  /** 땅 파는 소리(너구리가 동굴로 들어감). */
  dig: { category: 'effect', parts: () => [noise(0, 0.18, 0.35, 350), noise(0.2, 0.15, 0.3, 300), tone(700, 0.05, 0.08, 0.06, 'sine', 900)] },
  /** 땅속 "두두둑". */
  rumble: { category: 'effect', parts: () => [tone(80, 0, 0.18, 0.25, 'sine', 60), noise(0, 0.12, 0.2, 250)] },
  /** "뿅!"(튀어나옴). */
  pop: { category: 'effect', parts: () => [tone(400, 0, 0.12, 0.2, 'sine', 1200)] },

  // ── 공유 판 ──
  /** 크래시 출발(시동). */
  engine: { category: 'effect', parts: () => [noise(0, 0.5, 0.3, 220), tone(80, 0, 0.5, 0.2, 'sawtooth', 160)] },
  /** 배수 단계(2·5·10배) 넘음. level이 클수록 높게. */
  milestone: { category: 'effect', parts: (level) => [tone(1047 * (1 + Math.min(3, level) * 0.26), 0, 0.18, 0.13, 'sine')] },
  /** 멈춤 성공(금전등록기). */
  cashout: { category: 'effect', parts: () => [noise(0, 0.05, 0.4, 2000), tone(2093, 0.04, 0.35, 0.14, 'sine'), tone(2637, 0.08, 0.3, 0.08, 'sine')] },
  /** 터짐. */
  explosion: { category: 'effect', parts: () => [noise(0, 0.7, 0.6, 500), noise(0, 0.3, 0.4, 1500), tone(90, 0, 0.7, 0.3, 'sawtooth', 35)] },
  /** 출발·결승 호루라기. */
  whistle: { category: 'effect', parts: () => [tone(2500, 0, 0.12, 0.08, 'square'), tone(2600, 0.14, 0.28, 0.08, 'square')] },
  /** 관중 "와"(선두 바뀜). */
  cheer: { category: 'effect', parts: () => [noise(0, 0.6, 0.18, 1100), noise(0.1, 0.5, 0.12, 700)] },
  /** 발소리 한 걸음. */
  step: { category: 'effect', parts: (level) => [tone(level ? 160 : 120, 0, 0.05, 0.14, 'sine', 80), noise(0, 0.03, 0.12, 600)] },

  // ── 멀티 포커 ──
  /** 내 차례(맑은 2음). 화면이 가려져도 난다. */
  turn: { category: 'alert', parts: () => [tone(880, 0, 0.14, 0.18, 'sine'), tone(1320, 0.15, 0.22, 0.18, 'sine')] },
  /** 내 차례 남은 시간 경고. */
  hurry: { category: 'alert', parts: (level) => [tone(level ? 1500 : 1100, 0, 0.05, 0.16, 'square')] },
  /** 누가 들어옴(문 열림)·나감(닫힘). */
  join: { category: 'effect', parts: () => [tone(330, 0, 0.1, 0.1, 'sine'), tone(495, 0.08, 0.14, 0.1, 'sine')] },
  leave: { category: 'effect', parts: () => [tone(495, 0, 0.1, 0.1, 'sine'), tone(330, 0.08, 0.14, 0.1, 'sine')] },

  // ── 소통·상점 ──
  /** 채팅 메시지 받음("뽁"). */
  chatPop: { category: 'alert', parts: () => [tone(900, 0, 0.06, 0.12, 'sine', 1300)] },
  /** 새 메시지(딩동). */
  mail: { category: 'alert', parts: () => [tone(1319, 0, 0.25, 0.14, 'sine'), tone(1047, 0.22, 0.4, 0.14, 'sine')] },
  /** 상점 구매(금전등록기). */
  purchase: { category: 'effect', parts: () => [noise(0, 0.05, 0.4, 2000), tone(2093, 0.04, 0.35, 0.14, 'sine'), ...coins(4, 0.1, 0.05, 0.5)] },
  /** 착용("스륵"). */
  equip: { category: 'effect', parts: () => [noise(0, 0.2, 0.25, 2500)] },
} satisfies Record<string, Recipe>;

export type SoundName = keyof typeof RECIPES;

/** 칩 금액을 소리 단계로. */
export const chipLevel = (value: number) => value >= 50_000 ? 3 : value >= 10_000 ? 2 : value >= 1_000 ? 1 : 0;

/** 받은 칩이 이만큼 이상이면 큰 이김 소리. */
export const BIG_WIN = 100_000;

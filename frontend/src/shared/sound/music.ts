import type { Part } from './recipes';

/**
 * 배경음 테마. 마디마다 부드러운 화음 하나(전자 피아노처럼 천천히 사라지는 소리)를 Web Audio로 낸다(파일 없음).
 * 로비는 라운지, 카드 게임은 낮은 재즈, 머신·테이블은 밝게, 멀티 포커는 차례 알림이 잘 들리게 조용히.
 * 크래시·경주는 게임 소리가 곧 진행 상황이라 배경음이 없다(2026-11-05 설계).
 */
export type MusicTheme = 'lounge' | 'cards' | 'machines' | 'poker';

/** 배경음은 효과음보다 훨씬 작게. */
export const MUSIC_GAIN = 0.35;

const note = (midi: number) => 440 * 2 ** ((midi - 69) / 12);
const chord = (notes: number[], d: number, g: number, spread = 0): Part[] =>
  notes.map((n, i) => ({ kind: 'tone', f: note(n), t: i * spread, d, g, wave: i === 0 ? 'sine' : 'triangle' }));

// 화음 진행(미디 번호). 첫 음은 베이스.
const LOUNGE = [[48, 64, 67, 71], [45, 64, 67, 72], [50, 65, 69, 72], [43, 65, 67, 71]];   // Cmaj7 Am7 Dm7 G7
const CARDS = [[38, 60, 64, 65], [43, 59, 64, 65], [36, 59, 62, 64], [45, 61, 64, 67]];    // Dm9 G13 Cmaj9 A7
const MACHINES = [[41, 65, 69, 72], [43, 67, 71, 74], [40, 64, 67, 71], [45, 64, 69, 72]]; // F G Em Am
const POKER = [[45, 60, 64, 71], [41, 60, 64, 69]];                                          // Am9 Fmaj7

export const MUSIC: Record<MusicTheme, { barMs: number; bar: (n: number) => Part[] }> = {
  lounge: { barMs: 3200, bar: (n) => chord(LOUNGE[n % LOUNGE.length], 2.9, 0.05, 0.04) },
  cards: { barMs: 3600, bar: (n) => chord(CARDS[n % CARDS.length], 3.3, 0.045, 0.06) },
  machines: { barMs: 2800, bar: (n) => chord(MACHINES[n % MACHINES.length], 2.5, 0.045, 0.12) },
  poker: { barMs: 4800, bar: (n) => chord(POKER[n % POKER.length], 4.4, 0.03) },
};

/** 화면 경로별 배경음. 없는 화면(크래시·경주·관리자·음성 실험실)은 null. */
export function musicFor(route: string): MusicTheme | null {
  if (route === 'home' || route === 'shop' || route === 'my' || route === 'friends') return 'lounge';
  if (['baccarat', 'blackjack', 'dragon-tiger', 'baccarat-squeeze', 'dragon-tiger-squeeze', 'video-poker', 'ultimate-holdem'].includes(route)) return 'cards';
  if (['slot', 'roulette', 'sic-bo', 'raccoon-hunt'].includes(route)) return 'machines';
  if (['seven-poker', 'holdem', 'hilo'].includes(route)) return 'poker';
  return null;
}

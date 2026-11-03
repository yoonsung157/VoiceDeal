import { OUTSIDE_INFO } from '../roulette/board';
import type { OutsideSpot } from '../roulette/board';
import { CAVE_LABELS } from '../raccoonHunt/caves';

/** 관리자 게임 기록의 베팅 위치. bets.target 코드를 화면 말로 바꾼다. 룰렛은 한 줄에 여러 자리가 있어 spots("RED:1000,17:500")로, 크래시는 멈춘 배수("2.35")를 spots로 받는다. */
const TARGETS: Record<string, string> = {
  PLAYER: '플레이어', BANKER: '뱅커', TIE: '타이',
  HAND_1: '첫 번째 손', HAND_2: '두 번째 손(스플릿)', DOUBLE_1: '첫 번째 손 더블', DOUBLE_2: '두 번째 손 더블', INSURANCE: '보험',
  SEVEN_POKER: '팟', HOLDEM: '팟', SLOT: '스핀', VIDEO_POKER: '기본 베팅',
  DT_DRAGON: '드래곤', DT_TIGER: '타이거', DT_TIE: '타이', DT_SUITED_TIE: '같은 무늬 타이',
  RH_CAVE_1: CAVE_LABELS[1], RH_CAVE_2: CAVE_LABELS[2], RH_CAVE_3: CAVE_LABELS[3],
  UTH_ANTE: '앤티', UTH_BLIND: '블라인드', UTH_PLAY: '플레이', UTH_TRIPS: '트립스',
};

function sicBo(code: string): string | undefined {
  const fixed: Record<string, string> = { SMALL: '소', BIG: '대', ODD: '홀', EVEN: '짝', ANY_TRIPLE: '아무 트리플' };
  if (fixed[code]) return fixed[code];
  const m = /^(TOTAL|SINGLE|DOUBLE|TRIPLE|PAIR)_(\d+)$/.exec(code);
  if (!m) return undefined;
  const [, kind, n] = m;
  return kind === 'TOTAL' ? `합계 ${n}` : kind === 'SINGLE' ? `숫자 ${n}` : kind === 'DOUBLE' ? `더블 ${n}` : kind === 'TRIPLE' ? `트리플 ${n}` : `${n[0]}·${n[1]} 조합`;
}

function rouletteSpot(spot: string): string {
  if (/^\d+$/.test(spot)) return `${spot}번`;
  const outside = OUTSIDE_INFO[spot as OutsideSpot];
  return outside ? outside.label : spot;
}

export function betPlace(target: unknown, spots?: unknown): string {
  const code = typeof target === 'string' ? target : '';
  if (code === 'ROULETTE' && typeof spots === 'string' && spots) {
    return spots.split(',').map((part) => {
      const [spot, amount] = part.split(':');
      return `${rouletteSpot(spot)} ${Number(amount).toLocaleString('ko-KR')}`;
    }).join(' · ');
  }
  if (code === 'CRASH') return typeof spots === 'string' && spots ? `크래시 · ${Number(spots).toFixed(2)}배 멈춤` : '크래시';
  if (/^RR_[1-3]$/.test(code)) return `너구리 경주 ${code.slice(3)}번`;
  if (code.startsWith('SIC_BO_')) return sicBo(code.slice('SIC_BO_'.length)) ?? code;
  return TARGETS[code] ?? (code || '—');
}

const OUTCOMES: Record<string, string> = { WIN: '이김', LOSE: '짐', PUSH: '비김', VOID: '환불' };
/** 아직 정산 전이면 결과가 없어 "진행 중"이다. */
export const betOutcome = (outcome: unknown) => typeof outcome === 'string' ? OUTCOMES[outcome] ?? outcome : '진행 중';
/** 게임 기록 줄의 결과 색(CSS `.outcome-*`). 이김 초록·짐 빨강·비김 금색·환불 회색·진행 중 하늘색. */
export const outcomeTone = (outcome: unknown): 'win' | 'lose' | 'push' | 'void' | 'open' =>
  outcome === 'WIN' ? 'win' : outcome === 'LOSE' ? 'lose' : outcome === 'PUSH' ? 'push' : outcome === 'VOID' ? 'void' : 'open';

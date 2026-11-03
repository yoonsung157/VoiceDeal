import { ROUTE_HREF } from '../../app/routes';

/** 로비 게임 칸. type은 서버의 game_sessions.game_type(최근 플레이한 게임과 짝 맞추기). */
export interface LobbyGame { key: string; type: string; name: string; en: string; href: string }

export const GAMES: LobbyGame[] = [
  { key: 'baccarat', type: 'BACCARAT', name: '바카라', en: 'BACCARAT', href: ROUTE_HREF.baccarat },
  { key: 'blackjack', type: 'BLACKJACK', name: '블랙잭', en: 'BLACKJACK', href: ROUTE_HREF.blackjack },
  { key: 'poker', type: 'SEVEN_POKER', name: '세븐 포커', en: 'SEVEN POKER', href: ROUTE_HREF['seven-poker'] },
  { key: 'videopoker', type: 'VIDEO_POKER', name: '비디오 포커', en: 'VIDEO POKER', href: ROUTE_HREF['video-poker'] },
  { key: 'slot', type: 'SLOT', name: '슬롯', en: 'SLOT', href: ROUTE_HREF.slot },
  { key: 'roulette', type: 'ROULETTE', name: '룰렛', en: 'ROULETTE', href: ROUTE_HREF.roulette },
  { key: 'dragontiger', type: 'DRAGON_TIGER', name: '드래곤 타이거', en: 'DRAGON TIGER', href: ROUTE_HREF['dragon-tiger'] },
  { key: 'sicbo', type: 'SIC_BO', name: '다이사이', en: 'SIC BO', href: ROUTE_HREF['sic-bo'] },
  { key: 'holdem', type: 'HOLDEM', name: '텍사스 홀덤', en: "TEXAS HOLD'EM", href: ROUTE_HREF.holdem },
  { key: 'hilo', type: 'HILO', name: '하이로우', en: 'HI-LO', href: ROUTE_HREF.hilo },
  { key: 'ultimateholdem', type: 'ULTIMATE_HOLDEM', name: '얼티밋 홀덤', en: "ULTIMATE HOLD'EM", href: ROUTE_HREF['ultimate-holdem'] },
  { key: 'raccoonhunt', type: 'RACCOON_HUNT', name: '너구리 찾기', en: 'RACCOON HUNT', href: ROUTE_HREF['raccoon-hunt'] },
  { key: 'crash', type: 'CRASH', name: '너구리 크래시', en: 'CRASH', href: ROUTE_HREF.crash },
  { key: 'raccoonrace', type: 'RACCOON_RACE', name: '너구리 경주', en: 'RACCOON RACE', href: ROUTE_HREF['raccoon-race'] },
  { key: 'baccaratsqueeze', type: 'BACCARAT_SQUEEZE', name: '바카라(스퀴즈)', en: 'BACCARAT SQUEEZE', href: ROUTE_HREF['baccarat-squeeze'] },
  { key: 'dtsqueeze', type: 'DRAGON_TIGER_SQUEEZE', name: '드래곤타이거(스퀴즈)', en: 'DRAGON TIGER SQUEEZE', href: ROUTE_HREF['dragon-tiger-squeeze'] },
];

/** 로비에서 묶어 보여 줄 분류. 다른 사람과 함께하는 게임은 멀티플레이에 모은다. */
export const GROUPS = [
  { key: 'card', title: '카드 게임', games: ['baccarat', 'baccaratsqueeze', 'blackjack', 'videopoker', 'dragontiger', 'dtsqueeze', 'ultimateholdem'] },
  { key: 'table', title: '머신·테이블 게임', games: ['crash', 'raccoonrace', 'slot', 'roulette', 'sicbo', 'raccoonhunt'] },
  { key: 'multi', title: '멀티플레이', games: ['poker', 'holdem', 'hilo'] },
];

export const gameByType = (type: string) => GAMES.find((game) => game.type === type);

/** "방금", "5분 전", "3시간 전", "2일 전". 미래 시각(시계 차이)은 방금으로 본다. */
export function ago(iso: string, now = Date.now()) {
  const minutes = Math.floor((now - Date.parse(iso)) / 60000);
  if (!Number.isFinite(minutes) || minutes < 1) return '방금';
  if (minutes < 60) return `${minutes}분 전`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours}시간 전`;
  return `${Math.floor(hours / 24)}일 전`;
}

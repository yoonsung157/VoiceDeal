import type { LobbyGame } from './games';

/** 로비의 작은 게임 칸: 영문 이름과 한글 이름만. note는 최근 게임의 "3시간 전" 같은 덧말. */
export function GameTile({ game, note }: { game: LobbyGame; note?: string }) {
  return <a className={`game-card game-${game.key}`} href={game.href}>
    <span className="game-en">{game.en}</span>
    <span className="game-name">{game.name}</span>
    {note && <span className="game-note">{note}</span>}
  </a>;
}

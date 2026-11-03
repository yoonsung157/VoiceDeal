import { useEffect, useState } from 'react';
import { recentGames } from './api';
import type { RecentGame } from './api';
import { GameTile } from './GameTile';
import { ago, gameByType } from './games';

/** 로비 맨 위의 최근 플레이한 게임. 로비에 들어올 때마다 새로 부르고, 못 불러오거나 아직 플레이한 게임이 없으면 감춘다. */
export function RecentGames() {
  const [items, setItems] = useState<RecentGame[]>();
  useEffect(() => {
    const controller = new AbortController();
    recentGames(controller.signal).then(setItems).catch(() => undefined);
    return () => controller.abort();
  }, []);
  const known = (items ?? []).flatMap((item) => { const game = gameByType(item.game); return game ? [{ game, at: item.lastPlayedAt }] : []; });
  if (!known.length) return null;
  return <div className="game-group recent-games" role="group" aria-labelledby="games-recent">
    <h3 className="game-group-title" id="games-recent">최근 플레이한 게임</h3>
    <div className="game-grid">{known.map(({ game, at }) => <GameTile key={game.key} game={game} note={ago(at)} />)}</div>
  </div>;
}

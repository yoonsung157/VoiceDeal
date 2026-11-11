import { useEffect, useState } from 'react';
import { onServerBack } from '../../shared/api/serverBack';
import { browserStorage } from '../../shared/storage';
import type { Storage } from '../../shared/storage';
import { recentGames } from './api';
import type { RecentGame } from './api';
import { GameTile } from './GameTile';
import { ago, gameByType } from './games';

const COUNT_KEY = 'voicedeal.recentGameCount';
const MAX = 4;

/** 불러오는 동안 미리 깔아 둘 빈 칸 수: 지난번에 본 개수(0~4), 처음이면 4. */
export function placeholderCount(storage: Storage = browserStorage): number {
  const raw = storage.get(COUNT_KEY);
  const saved = Number(raw);
  return raw !== null && raw !== '' && Number.isInteger(saved) && saved >= 0 && saved <= MAX ? saved : MAX;
}

type State = { kind: 'loading' } | { kind: 'ready'; items: RecentGame[] } | { kind: 'failed' };

/**
 * 로비 맨 위의 최근 플레이한 게임. 로비에 들어올 때마다 새로 부른다.
 * 틀(제목·칸 자리)을 먼저 그려 두고 내용만 채워서, 다 불러온 뒤에 칸이 튀어나와 아래 게임 목록이 밀리지 않게 한다.
 * 빈 칸 수는 지난번 개수를 기억해 맞춘다. 아직 플레이한 게임이 없거나 못 불러오면 틀 안에 한 줄 안내를 둔다.
 */
export function RecentGames() {
  const [state, setState] = useState<State>({ kind: 'loading' });
  const [slots] = useState(() => placeholderCount());
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    recentGames(controller.signal).then((items) => setState({ kind: 'ready', items })).catch(() => {
      if (!controller.signal.aborted) setState({ kind: 'failed' });
    });
    return () => controller.abort();
  }, [attempt]);
  // 배포·재시작 중이라 못 불러왔으면 서버가 돌아올 때 다시 부른다(새로고침하지 않아도 채워지게).
  useEffect(() => state.kind === 'failed' ? onServerBack(() => setAttempt((n) => n + 1)) : undefined, [state.kind]);
  const known = state.kind === 'ready'
    ? state.items.flatMap((item) => { const game = gameByType(item.game); return game ? [{ game, at: item.lastPlayedAt }] : []; })
    : [];
  useEffect(() => { if (state.kind === 'ready') browserStorage.set(COUNT_KEY, String(Math.min(known.length, MAX))); }, [state, known.length]);

  return <div className="game-group recent-games" role="group" aria-labelledby="games-recent" aria-busy={state.kind === 'loading'}>
    <h3 className="game-group-title" id="games-recent">최근 플레이한 게임</h3>
    {state.kind === 'loading' && (slots
      ? <div className="game-grid" aria-hidden="true">{Array.from({ length: slots }, (_, i) => <span key={i} className="game-card game-card-placeholder">
        {/* 진짜 칸과 같은 줄(영문·이름·"3시간 전")을 보이지 않게 채워 높이를 똑같이 맞춘다. */}
        <span className="game-en">&nbsp;</span><span className="game-name">&nbsp;</span><span className="game-note">&nbsp;</span>
      </span>)}</div>
      : <p className="recent-empty" aria-hidden="true" />)}
    {state.kind === 'ready' && (known.length
      ? <div className="game-grid">{known.map(({ game, at }) => <GameTile key={game.key} game={game} note={ago(at)} />)}</div>
      : <p className="recent-empty">아직 플레이한 게임이 없어요. 아래에서 골라 보세요.</p>)}
    {state.kind === 'failed' && <p className="recent-empty">최근 게임을 불러오지 못했어요.</p>}
  </div>;
}

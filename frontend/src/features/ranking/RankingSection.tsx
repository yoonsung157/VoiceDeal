import { useEffect, useState } from 'react';
import { onServerBack } from '../../shared/api/serverBack';
import { ranking } from './api';
import type { RankingEntry } from './api';
import { NameTag } from '../../shared/ui/NameTag';

/**
 * 로비의 칩 랭킹(지금 잔액 상위 3명). 로비에 들어올 때마다 새로 불러온다.
 * 틀(제목·3줄 자리)을 먼저 그려 두고 내용만 채워서, 불러온 뒤 칸이 튀어나오지 않게 한다. 못 불러오면 틀 안에 한 줄 안내를 둔다.
 * 잔액 변경 이벤트(CHIPS_CHANGED)는 이 요청에도 발생하므로 듣지 않는다(듣으면 끝없이 다시 부른다).
 */
export function RankingSection() {
  const [items, setItems] = useState<RankingEntry[] | 'failed'>();
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    ranking(controller.signal).then((result) => setItems(result.items)).catch(() => { if (!controller.signal.aborted) setItems('failed'); });
    return () => controller.abort();
  }, [attempt]);
  // 배포·재시작 중이라 못 불러왔으면 서버가 돌아올 때 다시 부른다.
  const failed = items === 'failed';
  useEffect(() => failed ? onServerBack(() => setAttempt((n) => n + 1)) : undefined, [failed]);
  return <section className="lobby-section ranking-panel" aria-labelledby="ranking-title" aria-busy={!items}>
    <p className="eyebrow">RANKING</p>
    <h2 id="ranking-title">칩 랭킹 <span className="ranking-sub">지금 가진 칩 순 · 상위 3명</span></h2>
    {!items
      ? <ol className="ranking" aria-hidden="true">{[1, 2, 3].map((rank) => <li key={rank} className={`rank-${rank} placeholder-row`}>
        <b className="rank-no">{rank}</b><span className="rank-name">&nbsp;</span><span className="rank-chips">&nbsp;</span>
      </li>)}</ol>
      : items === 'failed'
        ? <p className="account-meta">랭킹을 불러오지 못했어요.</p>
        : items.length
          ? <ol className="ranking">{items.map((entry) => <li key={entry.rank} className={`rank-${entry.rank}`}>
            <b className="rank-no" aria-label={`${entry.rank}위`}>{entry.rank}</b>
            <span className="rank-name"><NameTag name={entry.nickname} frame={entry.nameFrame} color={entry.nameColor} /></span>
            <span className="rank-chips">{entry.balance.toLocaleString('ko-KR')}칩</span>
          </li>)}</ol>
          : <p className="account-meta">아직 랭킹에 오른 회원이 없어요.</p>}
  </section>;
}

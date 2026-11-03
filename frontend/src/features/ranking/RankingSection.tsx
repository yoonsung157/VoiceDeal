import { useEffect, useState } from 'react';
import { ranking } from './api';
import type { RankingEntry } from './api';
import { NameTag } from '../../shared/ui/NameTag';

/**
 * 로비의 칩 랭킹(지금 잔액 상위 3명). 로비에 들어올 때마다 새로 불러온다. 못 불러오면 조용히 감춘다.
 * 잔액 변경 이벤트(CHIPS_CHANGED)는 이 요청에도 발생하므로 듣지 않는다(듣으면 끝없이 다시 부른다).
 */
export function RankingSection() {
  const [items, setItems] = useState<RankingEntry[]>();
  useEffect(() => {
    const controller = new AbortController();
    ranking(controller.signal).then((result) => setItems(result.items)).catch(() => undefined);
    return () => controller.abort();
  }, []);
  if (!items) return null;
  return <section className="lobby-section ranking-panel" aria-labelledby="ranking-title">
    <p className="eyebrow">RANKING</p>
    <h2 id="ranking-title">칩 랭킹 <span className="ranking-sub">지금 가진 칩 순 · 상위 3명</span></h2>
    {items.length
      ? <ol className="ranking">{items.map((entry) => <li key={entry.rank} className={`rank-${entry.rank}`}>
        <b className="rank-no" aria-label={`${entry.rank}위`}>{entry.rank}</b>
        <span className="rank-name"><NameTag name={entry.nickname} frame={entry.nameFrame} /></span>
        <span className="rank-chips">{entry.balance.toLocaleString('ko-KR')}칩</span>
      </li>)}</ol>
      : <p className="account-meta">아직 랭킹에 오른 회원이 없어요.</p>}
  </section>;
}

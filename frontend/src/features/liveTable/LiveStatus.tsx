import type { LinkStatus } from '../sevenPoker/socket';
import { secondsLeft } from './api';
import type { TableView } from './api';
import { useKeySound } from '../../shared/sound/useSound';

/** 판 진행 줄: 지금 단계, 베팅 남은 시간 막대, 보는 사람 수, 새 슈 안내. */
export function LiveStatus<R>({ view, serverNow, link, revealing }: {
  view: TableView<R> | null; serverNow: number; link: LinkStatus; revealing: boolean;
}) {
  const left = view ? secondsLeft(view.phaseEndsAt, serverNow) : null;
  const open = view?.phase === 'BETTING' && left !== null && left > 0;
  // 소리: 새 판(새 슈면 카드 섞기), 베팅 남은 5초 똑딱(2초부터 급하게), 베팅 마감.
  useKeySound(open ? view.roundId : null, view?.newShoe ? 'shuffle' : 'bell');
  useKeySound(open && left <= 5 ? `${view.roundId}-${left}` : null, 'tick', left !== null && left <= 2 ? 1 : 0);
  useKeySound(view && view.roundId && (view.phase === 'CLOSING' || (view.phase === 'BETTING' && left === 0)) ? view.roundId : null, 'closed');
  // 연결 전에도 진행 줄·시간 막대 자리를 똑같이 두어, 판 정보가 들어올 때 아래 테이블이 밀리지 않게 한다.
  if (!view) return <div className="live-status" role="status">
    <div className="live-status-row"><span>테이블에 연결하는 중</span><span className="live-meta">&nbsp;</span></div>
    <div className="live-timer" aria-hidden="true"><i style={{ transform: 'scaleX(0)' }} /></div>
  </div>;
  const betting = view.phase === 'BETTING' && left !== null && left > 0;
  const text = betting ? `베팅 시간 · ${left}초`
    : view.phase === 'BETTING' || view.phase === 'CLOSING' ? '베팅 마감 · 카드를 나누는 중'
      : view.phase === 'SHOWING' ? (revealing ? '카드 공개 중' : `결과 · 다음 판 ${left ?? 0}초 뒤`)
        : '다음 판을 준비하는 중';
  const ratio = betting && view.phaseEndsAt
    ? Math.min(1, Math.max(0, (Date.parse(view.phaseEndsAt) - serverNow) / (view.bettingSeconds * 1000))) : 0;
  return <div className={`live-status${betting && left <= 5 ? ' hurry' : ''}`}>
    <div className="live-status-row">
      <span role="timer" aria-live="off">{view.roundNo !== null && <b>#{view.roundNo} </b>}{text}</span>
      <span className="live-meta">
        {view.newShoe && view.phase !== 'IDLE' && <span className="live-shoe">새 슈</span>}
        <span>슈 {view.shoeNo} · 남은 카드 {view.cardsLeft}장</span>
        <span>접속 {view.watchers}명</span>
        {link !== 'live' && <span className="live-link">{link === 'down' ? '실시간 연결 끊김 · 다시 연결 중' : '실시간 연결 중'}</span>}
      </span>
    </div>
    <div className="live-timer" aria-hidden="true"><i style={{ transform: `scaleX(${ratio})` }} /></div>
  </div>;
}

/** 자리마다 모든 사람의 베팅 합계·인원. 아무도 안 걸었으면 null. */
export function spotTotalText<R>(view: TableView<R> | null, spot: string): string | null {
  const total = view?.totals.find((t) => t.spot === spot);
  return total ? `전체 ${total.amount.toLocaleString('ko-KR')}칩 · ${total.players}명` : null;
}

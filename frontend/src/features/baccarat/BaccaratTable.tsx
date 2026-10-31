import { useState } from 'react';
import type { Card, Side } from './api';
import { SIDE_LABELS, TOP_UP_BELOW, formatChips } from './betting';
import { cardFace, revealOrder } from './cards';
import { BaccaratVoice } from './BaccaratVoice';
import { useBaccarat } from './useBaccarat';
import type { TablePhase } from './useBaccarat';

const SIDES: { side: Side; payout: string }[] = [
  { side: 'PLAYER', payout: '2.00x' }, { side: 'TIE', payout: '9.00x' }, { side: 'BANKER', payout: '1.95x' },
];
const CHIPS = [100, 1000, 5000];
const STATUS: Partial<Record<TablePhase, string>> = {
  loading: '테이블 정보를 불러오는 중', starting: '베팅 접수 중', retrying: '응답이 늦어 같은 요청으로 다시 확인하는 중',
  revealing: '카드 공개 중', offline: '서버에 연결할 수 없어요',
};
const OUTCOME: Record<string, string> = { WIN: '적중', LOSE: '미적중', PUSH: '무승부 · 원금 반환' };

function Hand({ title, side, cards, score, shown, winner }: {
  title: string; side: 'player' | 'banker'; cards: Card[]; score: number | null; shown: Set<string>; winner: boolean;
}) {
  return <div className={`hand hand-${side}${winner ? ' winner' : ''}`}>
    <p className="hand-title">{title}{score !== null && <b> · {score}</b>}{winner && <span className="win-tag">WIN</span>}</p>
    <div className="hand-cards">
      {[0, 1, 2].map((i) => {
        const card = cards[i];
        if (card && shown.has(`${side}-${i}`)) {
          const face = cardFace(card);
          return <div key={i} className={`card face${face.red ? ' red' : ''}`} aria-label={face.label}><span>{face.rank}</span><span>{face.suit}</span></div>;
        }
        return <div key={i} className={`card back${i === 2 && !card ? ' empty' : ''}`} aria-hidden="true" />;
      })}
    </div>
  </div>;
}

function DevUserGate({ onCreate, message }: { onCreate: (nickname: string) => void; message: string }) {
  const [nickname, setNickname] = useState('');
  return <form className="dev-user" onSubmit={(event) => { event.preventDefault(); onCreate(nickname); }}>
    <p className="eyebrow">DEV ONLY</p>
    <h3>개발용 사용자 만들기</h3>
    <p className="muted">로그인 전 임시 방식이에요. 새 사용자는 10,000칩으로 시작해요.</p>
    <label className="field">닉네임<input value={nickname} maxLength={30} onChange={(event) => setNickname(event.target.value)} placeholder="윤성" /></label>
    <button type="submit" className="primary">사용자 만들기</button>
    {message && <p role="alert" className="message">{message}</p>}
  </form>;
}

export function BaccaratTable() {
  const game = useBaccarat();
  if (game.phase === 'needUser') return <section className="baccarat"><DevUserGate onCreate={(n) => void game.createUser(n)} message={game.message} /></section>;

  const { table, bet, result, phase } = game;
  const shown = new Set(result ? revealOrder(result).slice(0, game.revealed).map((s) => `${s.side}-${s.index}`) : []);
  const finished = phase === 'done' && result;
  const status = STATUS[phase] ?? (finished ? '' : game.blocked ?? '게임을 시작할 수 있어요');

  return <section className="baccarat" aria-labelledby="baccarat-title">
    <div className="table-hud">
      <div>
        <p className="eyebrow">LIVE PLAY · 8-DECK SHOE</p>
        <h2 id="baccarat-title">바카라 (Baccarat)</h2>
      </div>
      <div className="balance">
        <span className="coin" aria-hidden="true">₩</span>
        <div><p className="label">CHIP BALANCE</p><p className="amount">{table ? formatChips(table.balance) : '—'} 칩</p></div>
        <button type="button" className="charge" onClick={() => void game.charge()}
          disabled={!game.editable || !table || table.balance >= TOP_UP_BELOW}
          aria-label="무료 충전" title="잔액이 100칩 미만일 때 충전할 수 있어요">+충전</button>
      </div>
    </div>
    <p className="dev-line">개발용 사용자 #{game.userId} · <button type="button" className="link" onClick={game.switchUser}>다른 사용자</button></p>

    <div className="hands">
      <Hand title="PLAYER" side="player" cards={result?.playerCards ?? []} shown={shown}
        score={finished ? result.playerScore : null} winner={Boolean(finished && result.winner === 'PLAYER')} />
      <Hand title="BANKER" side="banker" cards={result?.bankerCards ?? []} shown={shown}
        score={finished ? result.bankerScore : null} winner={Boolean(finished && result.winner === 'BANKER')} />
    </div>

    {finished && <p className={`outcome outcome-${result.outcome.toLowerCase()}`} role="status">
      {result.winner === 'TIE' ? '무승부' : `${SIDE_LABELS[result.winner]} 승리`} · {SIDE_LABELS[result.target]} {formatChips(result.stake)}칩 {OUTCOME[result.outcome]}
      {result.payout > 0 && <> · {formatChips(result.payout)}칩 지급</>}
    </p>}

    <p className="label">BET TARGET</p>
    <div className="targets" role="radiogroup" aria-label="베팅 대상">
      {SIDES.map(({ side, payout }) => <button key={side} type="button" role="radio" aria-checked={bet.target === side}
        aria-label={`${SIDE_LABELS[side]} ${payout}`}
        className={`target target-${side.toLowerCase()}${bet.target === side ? ' selected' : ''}`}
        disabled={!game.editable} onClick={() => game.pick(side)}>
        <span>{side}</span><b>{payout}</b><small>{SIDE_LABELS[side]}</small>
      </button>)}
    </div>

    <p className="label">BET AMOUNT · <b className="stake">{formatChips(bet.stake)}칩</b> <span className="muted">(100~10,000)</span></p>
    <div className="chips">
      {CHIPS.map((amount) => <button key={amount} type="button" disabled={!game.editable} onClick={() => game.add(amount)}>+{formatChips(amount)}</button>)}
      <button type="button" className="ghost" disabled={!game.editable} onClick={game.reset}>초기화</button>
    </div>

    <div className="table-actions">
      {phase === 'uncertain'
        ? <button type="button" className="primary" onClick={game.retry}>결과 다시 확인</button>
        : <button type="button" className="primary" disabled={!game.editable || Boolean(game.blocked)} onClick={game.start}>
          {phase === 'starting' || phase === 'retrying' ? '진행 중…' : '게임 시작'}</button>}
      <span role="status" className="table-status">{game.message || status}</span>
    </div>

    <BaccaratVoice game={game} />

    {game.history.length > 0 && <div className="bead" aria-label="이번 접속의 승리 기록">
      <p className="label">BEAD PLATE ROADMAP</p>
      <div className="bead-row">{game.history.map((side, i) => <span key={i} className={`bead-dot bead-${side.toLowerCase()}`}>{side[0]}</span>)}</div>
    </div>}
  </section>;
}

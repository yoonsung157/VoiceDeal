import { useRef, useState } from 'react';
import type { Card } from '../../shared/api/client';
import { cardFace, formatChips } from '../../shared/cards';
import { HelpDialog } from '../../shared/ui/HelpDialog';
import { Chip, ChipRack } from '../baccarat/ChipRack';
import { BIG_CHIP_VALUES, chipStack } from '../baccarat/chips';
import { addChip, betList, betTotal, blockReason, SPOT_INFO, WINNER_LABELS } from '../dragonTiger/spots';
import type { Bets, Spot } from '../dragonTiger/spots';
import { parseDragonTigerCommand } from '../dragonTiger/voiceCommand';
import { GameVoice } from '../voice/GameVoice';
import { lookupDragonTiger, playDragonTiger } from './api';
import type { DragonTigerSqueezeRequest, DragonTigerSqueezeResult } from './api';
import { parseOpenCommand } from './openCommand';
import { SqueezeCard } from './SqueezeCard';
import { slotKey, useSqueeze } from './useSqueeze';
import type { Slot } from './useSqueeze';
import { useRevealSpeed } from '../../shared/revealSpeed';

const OUTCOME: Record<string, string> = { WIN: '적중', LOSE: '미적중', HALF: '절반 반환' };

/** 드래곤 → 타이거 순서에서 조일 카드를 뺀 순서. */
const dealOrder = (r: DragonTigerSqueezeResult): Slot[] =>
  ([{ side: 'DRAGON', index: 0 }, { side: 'TIGER', index: 0 }] as Slot[]).filter((slot) => slotKey(slot) !== slotKey(r.squeeze));

function DragonTigerSqueezeHelp() {
  return <HelpDialog title="드래곤타이거(스퀴즈) 도움말">
    <h3>혼자 하는 스퀴즈 드래곤 타이거</h3>
    <p>모두 같이 보는 공유 판이 아니라 나 혼자 하는 판이에요. 자리에 칩을 올리고 딜을 누르면 드래곤·타이거에 한 장씩 나와요. 높은 카드가 이겨요(A가 가장 낮고 K가 가장 높음).</p>
    <h3>조이기</h3>
    <ul>
      <li>내가 건 쪽의 카드를 직접 조여요. 드래곤·타이거 양쪽에 걸었으면 더 많이 건 쪽, 타이에만 걸었으면 타이거 카드예요. 다른 카드는 딜러가 먼저 뒤집어요.</li>
      <li>① 세로: 카드를 아래로 끌어 윗줄 무늬 수를 살짝 봐요. 놓으면 다시 가리고 카드가 옆으로 돌아가요. ② 가로: 아래로 끌수록 한쪽 줄 → 가운데 → 전체가 열리고, 끝까지 끌면 뒤집혀요.</li>
      <li>끌지 않고 "세로로 살짝 보기"·"더 열기" 버튼을 눌러도 돼요. "바로 열기"는 언제든 남은 과정을 건너뛰어요.</li>
      <li>결과와 칩 정산은 딜할 때 이미 서버에 저장돼요.</li>
    </ul>
    <h3>배당과 베팅</h3>
    <ul>
      <li>드래곤·타이거 1:1(타이면 절반 반환), 타이 8:1, 같은 무늬 타이 50:1.</li>
      <li>여러 자리에 걸 수 있고 자리마다 100칩 단위, 합계 100칩 이상(최대 없음, 잔액까지). 판마다 8덱을 새로 섞어요.</li>
      <li>음성: "드래곤 천", "타이 백", "걸어", 조이는 중에는 "열어"(한 단계)·"바로 열어".</li>
    </ul>
  </HelpDialog>;
}

function Face({ card }: { card: Card }) {
  const face = cardFace(card);
  return <div className={`card face${face.red ? ' red' : ''}`} aria-label={face.label}><span>{face.rank}</span><span>{face.suit}</span></div>;
}

export function DragonTigerSqueezeTable() {
  const revealSpeed = useRevealSpeed();
  const game = useSqueeze<DragonTigerSqueezeRequest, DragonTigerSqueezeResult>({
    game: 'dragon-tiger', send: playDragonTiger, lookup: lookupDragonTiger, dealOrder,
    payout: (r) => r.totalPayout, winner: (r) => r.winner,
  });
  const [bets, setBets] = useState<Bets>({});
  const [selected, setSelected] = useState<Spot | null>(null);
  const [chip, setChip] = useState(100);
  const added = useRef<{ spot: Spot; amount: number }[]>([]);
  const version = useRef(0);
  const stacks = useRef<Partial<Record<Spot, HTMLElement | null>>>({});
  const { table, phase, result, revealed, stage } = game;
  const finished = phase === 'done' && result;
  const balance = table?.balance ?? 0;
  const total = betTotal(bets);
  const blocked = blockReason(bets, balance);

  const change = (next: Bets) => { version.current++; setBets(next); };
  const add = (amount: number) => {
    if (!game.editable || !selected) return false;
    const next = addChip(bets, selected, amount, balance);
    if (!next) { game.setMessage('잔액 안에서만 걸 수 있어요.'); return false; }
    added.current.push({ spot: selected, amount: (next[selected] ?? 0) - (bets[selected] ?? 0) });
    setChip(amount); change(next); game.setMessage('');
    return true;
  };
  const undo = () => {
    const last = added.current.pop();
    if (!last) { change({}); return; }
    const left = (bets[last.spot] ?? 0) - last.amount;
    change({ ...bets, [last.spot]: left > 0 ? left : undefined });
  };
  const deal = (current: Bets = bets) => {
    const reason = blockReason(current, balance);
    if (reason) { game.setMessage(reason); return; }
    game.play((requestId, expectedRoundNo) => ({ requestId, bets: betList(current), expectedRoundNo }));
  };

  const slotCard = (side: 'DRAGON' | 'TIGER') => result ? (side === 'DRAGON' ? result.dragon : result.tiger) : null;
  const hand = (side: 'DRAGON' | 'TIGER') => {
    const card = slotCard(side);
    const shown = card && revealed.has(`${side}-0`);
    const waiting = result && phase !== 'done' && result.squeeze.side === side;
    const won = finished && result.winner === side;
    return <div className={`dt-hand dt-hand-${side.toLowerCase()}${won ? ' won' : ''}`}>
      <p className="dt-hand-title">{side === 'DRAGON' ? '🐉 DRAGON' : '🐯 TIGER'}</p>
      {shown ? <Face card={card} /> : <div className="card back" aria-label={waiting ? '조일 카드' : '뒤집힌 카드'} />}
      <b className="dt-rank">{shown ? (side === 'DRAGON' ? result!.dragonRank : result!.tigerRank) : ' '}</b>
      {won && <span className="win-tag">승</span>}
    </div>;
  };
  const spot = (key: Spot) => {
    const info = SPOT_INFO[key];
    const stake = bets[key] ?? 0;
    const stack = chipStack(stake, BIG_CHIP_VALUES);
    const paid = finished && result.bets.find((b) => b.spot === key);
    return <button key={key} type="button" role="radio" aria-checked={selected === key} aria-label={`${info.label} ${info.odds}`}
      className={`dt-spot dt-${key.toLowerCase().replace('_', '-')}${selected === key ? ' selected' : ''}${paid && paid.payout > 0 ? ' win' : ''}${stake ? ' has-bet' : ''}`}
      disabled={!game.editable} onClick={() => { setSelected(key); game.setMessage(''); }}>
      <span className="spot-label">{info.label}</span>
      <span className="spot-odds">{info.odds}</span>
      <span className="chip-stack" ref={(el) => { stacks.current[key] = el; }}>
        {stack.map((value, i) => <Chip key={i === stack.length - 1 ? `top-${stake}` : i} value={value} mini />)}
      </span>
      {stake ? <span className={`zone-stake${paid && paid.payout > 0 ? ' paid' : ''}`}>{formatChips(stake)}</span> : null}
    </button>;
  };
  const squeezeCard = result && slotCard(result.squeeze.side === 'DRAGON' ? 'DRAGON' : 'TIGER');

  const status = phase === 'loading' ? '불러오는 중' : phase === 'sending' ? '딜 하는 중' : phase === 'retrying' ? '응답이 늦어 같은 요청으로 다시 확인하는 중'
    : phase === 'dealing' ? '딜러가 카드를 뒤집는 중' : phase === 'squeezing' ? '내 카드를 조여요' : phase === 'offline' ? '서버에 연결할 수 없어요'
    : !selected && total === 0 ? '자리를 고르고 칩을 올려 주세요' : blocked ?? '딜을 누르면 시작해요';

  return <section className="dragon-tiger squeeze" aria-labelledby="dtsq-title" data-reveal={revealSpeed}>
    <div className="table-hud">
      <div>
        <p className="eyebrow">SOLO · SQUEEZE · 판마다 새 8덱 · A LOW K HIGH</p>
        <div className="title-row"><h1 id="dtsq-title">드래곤타이거 (스퀴즈)</h1><DragonTigerSqueezeHelp /></div>
      </div>
    </div>

    <div className="dt-felt">
      <div className="dt-cards" aria-busy={phase === 'dealing'}>
        {hand('DRAGON')}
        <span className="dt-vs" aria-hidden="true">VS</span>
        {hand('TIGER')}
      </div>
    </div>

    {phase === 'squeezing' && squeezeCard && <SqueezeCard card={squeezeCard} stage={stage} onAdvance={game.advance} onOpenNow={game.openNow}
      label={result.squeeze.side === 'DRAGON' ? '드래곤 카드' : '타이거 카드'} />}

    {finished && <div className={`outcome outcome-${result.totalPayout > result.totalStake ? 'win' : result.totalPayout > 0 ? 'push' : 'lose'}`} role="status">
      {WINNER_LABELS[result.winner]}{result.winner === 'TIE' ? '' : ' 승리'}{result.suitedTie && ' · 같은 무늬'} · {result.dragonRank} : {result.tigerRank}
      {' · '}{formatChips(result.totalStake)}칩 걸어 {formatChips(result.totalPayout)}칩 받음
      <ul className="sicbo-wins">{result.bets.map((b) => <li key={b.spot}>{SPOT_INFO[b.spot].label} {formatChips(b.stake)} · {OUTCOME[b.outcome]}
        {b.payout > 0 && ` ${formatChips(b.payout)}`}</li>)}</ul>
    </div>}

    <div className="dt-board" role="radiogroup" aria-label="베팅 자리">
      {spot('DRAGON')}
      <div className="dt-ties">{spot('TIE')}{spot('SUITED_TIE')}</div>
      {spot('TIGER')}
    </div>

    <div className="bet-dock">
      <p className="label dt-chips-label">CHIPS · 합계 <b className="stake">{formatChips(total)}칩</b> <span className="muted">
        {selected ? `${SPOT_INFO[selected].label}에 올리기` : '칩을 올릴 자리를 먼저 골라 주세요'}</span></p>
      <div className="chip-rack dt-chip-rack">
        <ChipRack values={BIG_CHIP_VALUES} disabled={!game.editable || !selected} onAdd={add}
          target={() => (selected && stacks.current[selected]) || null} />
        <button type="button" className="ghost" disabled={!game.editable || total === 0} onClick={undo}>되돌리기</button>
        <button type="button" className="ghost" disabled={!game.editable || total === 0} onClick={() => { added.current = []; change({}); }}>초기화</button>
      </div>

      <div className="table-actions">
        {phase === 'uncertain'
          ? <button type="button" className="primary" onClick={game.retry}>결과 다시 확인</button>
          : <button type="button" className="primary" disabled={!game.editable || Boolean(blocked)} onClick={() => deal()}>
            {phase === 'sending' || phase === 'retrying' ? '딜 하는 중…' : '딜'}</button>}
        <span role="status" className="table-status">{game.message || status}</span>
      </div>
    </div>

    <GameVoice id="dtsq-voice-title" title="VOICE" talkLabel="누르고 말하기" mockLabel="가짜 응답 (“드래곤 천 걸어”)"
      help="예: “드래곤 천”, “타이 백”, “걸어”, 조이는 중 “열어”·“바로 열어”"
      ready={game.editable || phase === 'squeezing'} capture={() => version.current} mockPhrase={() => '드래곤 천 걸어'}
      apply={(transcript, ticket) => {
        if (phase === 'squeezing') {
          const open = parseOpenCommand(transcript);
          if (!open) return { message: '조이는 중이에요. “열어” 또는 “바로 열어”라고 말해 주세요.', applied: false };
          if (open === 'openNow') game.openNow(); else game.advance();
          return { message: open === 'openNow' ? '카드를 바로 열었어요.' : '한 단계 넘겼어요.', applied: true };
        }
        if (!game.editable) return { message: '지금은 베팅을 바꿀 수 없어요.', applied: false };
        if (ticket !== version.current) return { message: '말하는 동안 베팅이 바뀌어 적용하지 않았어요.', applied: false };
        const command = parseDragonTigerCommand(transcript);
        if (command.kind === 'reject') return { message: command.reason, applied: false };
        if (command.kind === 'cancel') { added.current = []; change({}); return { message: '베팅을 비웠어요.', applied: true }; }
        let next = bets;
        if (command.spot) {
          setSelected(command.spot);
          const amount = command.stake ?? chip;
          const raised = addChip(bets, command.spot, amount, balance);
          if (!raised) return { message: '잔액 안에서만 걸 수 있어요.', applied: false };
          next = raised;
          added.current = [];
          change(next);
        }
        if (!command.start) return { message: '칩을 올렸어요. 딜을 누르거나 “걸어”라고 말해 주세요.', applied: true };
        deal(next);
        return { message: '딜을 시작했어요.', applied: true };
      }} />

    {game.history.length > 0 && <div className="bead" aria-label="이번 접속의 승리 기록">
      <p className="label">BEAD PLATE · 이번 접속</p>
      <div className="bead-row">{game.history.map((w, i) => <span key={i} className={`bead-dot bead-${w === 'DRAGON' ? 'banker' : w === 'TIGER' ? 'player' : 'tie'}`}>{w[0]}</span>)}</div>
    </div>}
  </section>;
}

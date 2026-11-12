import { useRef, useState } from 'react';
import type { Card } from '../../shared/api/client';
import { cardFace, formatChips } from '../../shared/cards';
import { HelpDialog } from '../../shared/ui/HelpDialog';
import { RaccoonDealer } from '../../shared/ui/RaccoonDealer';
import type { Side } from '../baccarat/api';
import { SIDE_LABELS } from '../baccarat/betting';
import { Chip, ChipRack } from '../baccarat/ChipRack';
import { BIG_CHIP_VALUES, chipStack } from '../baccarat/chips';
import { parseBetCommand } from '../baccarat/voiceCommand';
import { GameVoice } from '../voice/GameVoice';
import { lookupBaccarat, playBaccarat } from './api';
import type { BaccaratSqueezeRequest, BaccaratSqueezeResult } from './api';
import { parseOpenCommand } from './openCommand';
import { SqueezeCard } from './SqueezeCard';
import { slotKey, useSqueeze } from './useSqueeze';
import type { Slot } from './useSqueeze';
import { useRevealSpeed } from '../../shared/revealSpeed';

const SIDES: { side: Side; payout: string }[] = [
  { side: 'PLAYER', payout: '2.00x' }, { side: 'TIE', payout: '9.00x' }, { side: 'BANKER', payout: '1.95x' },
];
const OUTCOME: Record<string, string> = { WIN: '적중', LOSE: '미적중', PUSH: '무승부 · 원금 반환' };
const points = (card: Card) => ({ ACE: 1, TWO: 2, THREE: 3, FOUR: 4, FIVE: 5, SIX: 6, SEVEN: 7, EIGHT: 8, NINE: 9 } as Record<string, number>)[card.rank] ?? 0;

/** 배분 순서(플레이어 → 뱅커 → 플레이어 → 뱅커 → 세 번째 카드들)에서 조일 카드를 뺀 순서. */
function dealOrder(r: BaccaratSqueezeResult): Slot[] {
  const order: Slot[] = [{ side: 'PLAYER', index: 0 }, { side: 'BANKER', index: 0 }, { side: 'PLAYER', index: 1 }, { side: 'BANKER', index: 1 }];
  if (r.playerCards.length === 3) order.push({ side: 'PLAYER', index: 2 });
  if (r.bankerCards.length === 3) order.push({ side: 'BANKER', index: 2 });
  return order.filter((slot) => slotKey(slot) !== slotKey(r.squeeze));
}

function Hand({ side, cards, revealed, squeezing, winner, finished }: {
  side: 'PLAYER' | 'BANKER'; cards: Card[]; revealed: Set<string>; squeezing: string | null; winner: boolean; finished: boolean;
}) {
  const shown = cards.filter((_, i) => revealed.has(`${side}-${i}`));
  const score = shown.length === cards.length && cards.length > 0 ? cards.reduce((s, c) => s + points(c), 0) % 10 : null;
  return <div className={`hand hand-${side.toLowerCase()}${winner ? ' winner' : ''}`}>
    <p className="hand-title">{side}{score !== null && <b> · {score}</b>}{winner && <span className="win-tag">WIN</span>}</p>
    <div className="hand-cards">
      {[0, 1, 2].map((i) => {
        const card = cards[i];
        const key = `${side}-${i}`;
        if (card && revealed.has(key)) {
          const face = cardFace(card);
          return <div key={i} className={`card face${face.red ? ' red' : ''}`} aria-label={face.label}><span>{face.rank}</span><span>{face.suit}</span></div>;
        }
        return <div key={i} className={`card back${finished && !card ? ' unused' : ''}`}
          aria-label={squeezing === key ? '조일 카드' : undefined} aria-hidden={squeezing === key ? undefined : true} />;
      })}
    </div>
  </div>;
}

function BaccaratSqueezeHelp() {
  return <HelpDialog title="바카라(스퀴즈) 도움말">
    <h3>혼자 하는 스퀴즈 바카라</h3>
    <p>모두 같이 보는 공유 판이 아니라 나 혼자 하는 판이에요. 자리에 칩을 올리고 딜을 누르면 카드가 나와요.</p>
    <h3>조이기</h3>
    <ul>
      <li>내가 건 쪽의 마지막 카드 한 장만 직접 조여요. 나머지 카드는 딜러가 차례로 뒤집어요.</li>
      <li>타이에 걸었으면 그 판에서 마지막으로 나온 카드를 조여요.</li>
      <li>① 세로: 카드를 아래로 끌어 윗줄 무늬 수를 살짝 봐요. 놓으면 다시 가리고 카드가 옆으로 돌아가요. ② 가로: 아래로 끌수록 한쪽 줄 → 가운데 → 전체가 열리고, 끝까지 끌면 뒤집혀요.</li>
      <li>끌지 않고 "세로로 살짝 보기"·"더 열기" 버튼을 눌러도 돼요. "바로 열기"는 언제든 남은 과정을 건너뛰어요.</li>
      <li>결과와 칩 정산은 딜할 때 이미 서버에 저장돼요. 조이는 동안 나가도 칩은 그대로 정산돼 있어요.</li>
    </ul>
    <h3>배당과 베팅</h3>
    <ul>
      <li>플레이어 2배, 뱅커 1.95배, 타이 9배(원금 포함). 무승부면 플레이어·뱅커 원금 반환.</li>
      <li>한 판에 한 자리, 100칩 이상 100칩 단위(최대 없음, 잔액까지). 판마다 8덱을 새로 섞어요.</li>
      <li>음성: "뱅커 오백"(자리와 금액을 말하면 바로 딜), "플레이어", "시작", 조이는 중에는 "열어"(한 단계)·"바로 열어".</li>
    </ul>
  </HelpDialog>;
}

export function BaccaratSqueezeTable() {
  const revealSpeed = useRevealSpeed();
  const game = useSqueeze<BaccaratSqueezeRequest, BaccaratSqueezeResult>({
    game: 'baccarat', send: playBaccarat, lookup: lookupBaccarat, dealOrder,
    payout: (r) => r.payout, winner: (r) => r.winner,
  });
  const [target, setTarget] = useState<Side | null>(null);
  const [stake, setStake] = useState(0);
  const added = useRef<number[]>([]);
  const version = useRef(0);
  const stacks = useRef<Partial<Record<Side, HTMLElement | null>>>({});
  const { table, phase, result, revealed, stage } = game;
  const finished = phase === 'done' && result;
  const squeezeKey = result && phase !== 'done' ? slotKey(result.squeeze) : null;
  const squeezeCard = result && (result.squeeze.side === 'PLAYER' ? result.playerCards : result.bankerCards)[result.squeeze.index];
  const balance = table?.balance ?? 0;
  const blocked = !target ? '베팅할 곳을 골라 주세요.' : stake < 100 ? '칩을 올려 주세요.' : stake > balance ? '잔액이 부족해요.' : null;

  const change = (next: Side | null, amount: number) => { version.current++; setTarget(next); setStake(amount); };
  const add = (amount: number) => {
    if (!game.editable || !target) return false;
    const room = Math.floor(balance / 100) * 100 - stake;
    const plus = Math.min(amount, room);
    if (plus < 100) { game.setMessage('잔액 안에서만 걸 수 있어요.'); return false; }
    added.current.push(plus); change(target, stake + plus); game.setMessage('');
    return true;
  };
  const deal = () => {
    if (blocked || !target) { game.setMessage(blocked ?? ''); return; }
    game.play((requestId, expectedRoundNo) => ({ requestId, target, stake, expectedRoundNo }));
  };

  const status = phase === 'loading' ? '불러오는 중' : phase === 'sending' ? '딜 하는 중' : phase === 'retrying' ? '응답이 늦어 같은 요청으로 다시 확인하는 중'
    : phase === 'dealing' ? '딜러가 카드를 뒤집는 중' : phase === 'squeezing' ? '내 카드를 조여요' : phase === 'offline' ? '서버에 연결할 수 없어요'
    : blocked ?? '딜을 누르면 시작해요';

  return <section className="baccarat squeeze" aria-labelledby="bsq-title" data-reveal={revealSpeed}>
    <div className="table-hud">
      <div>
        <p className="eyebrow">SOLO · SQUEEZE · 판마다 새 8덱</p>
        <div className="title-row"><h1 id="bsq-title">바카라 (스퀴즈)</h1><BaccaratSqueezeHelp /></div>
      </div>
    </div>

    <div className="bac-layout">
    <div className="felt bac-felt">
      <RaccoonDealer dealing={phase === 'dealing' || phase === 'sending'} />
      <div className="spots" role="radiogroup" aria-label="베팅 대상">
        <Hand side="PLAYER" cards={result?.playerCards ?? []} revealed={revealed} squeezing={squeezeKey}
          winner={Boolean(finished && result.winner === 'PLAYER')} finished={Boolean(finished)} />
        <Hand side="BANKER" cards={result?.bankerCards ?? []} revealed={revealed} squeezing={squeezeKey}
          winner={Boolean(finished && result.winner === 'BANKER')} finished={Boolean(finished)} />
        {SIDES.map(({ side, payout }) => {
          const selected = target === side;
          const stack = selected ? chipStack(stake, BIG_CHIP_VALUES) : [];
          return <button key={side} type="button" role="radio" aria-checked={selected} aria-label={`${SIDE_LABELS[side]} ${payout}`}
            className={`bet-zone zone-${side.toLowerCase()}${selected ? ' selected' : ''}${finished && result.winner === side ? ' winner' : ''}`}
            disabled={!game.editable} onClick={() => { change(side, stake); game.setMessage(''); }}>
            <span className="zone-name">{side}</span><b>{payout}</b><small>{SIDE_LABELS[side]}</small>
            <span className="chip-stack" ref={(el) => { stacks.current[side] = el; }}>
              {stack.map((value, i) => <Chip key={i === stack.length - 1 ? `top-${stake}` : i} value={value} mini />)}
            </span>
            {stake > 0 && selected && <span className="zone-stake">{formatChips(stake)}칩</span>}
          </button>;
        })}
      </div>
    </div>

    <div className="bac-controls">
    {phase === 'squeezing' && squeezeCard && <SqueezeCard card={squeezeCard} stage={stage} onAdvance={game.advance} onOpenNow={game.openNow}
      label={`${result.squeeze.side === 'PLAYER' ? '플레이어' : '뱅커'} ${result.squeeze.index + 1}번째 카드`} />}

    {finished && <p className={`outcome outcome-${result.outcome.toLowerCase()}`} role="status">
      {result.winner === 'TIE' ? '무승부' : `${SIDE_LABELS[result.winner]} 승리`} · P {result.playerScore} : {result.bankerScore} B
      {' · '}{SIDE_LABELS[result.target]} {formatChips(result.stake)}칩 {OUTCOME[result.outcome]}
      {result.payout > 0 && <> · {formatChips(result.payout)}칩 지급</>}
    </p>}

    <p className="label bac-chips-label">CHIPS · <b className="stake">{formatChips(stake)}칩</b> <span className="muted">
      {target ? `${SIDE_LABELS[target]}에 걸기 (100칩부터 · 잔액까지)` : '베팅할 곳을 먼저 골라 주세요'}</span></p>
    <div className="chip-rack bac-chip-rack">
      <ChipRack values={BIG_CHIP_VALUES} disabled={!game.editable || !target} onAdd={add}
        target={() => (target && stacks.current[target]) || null} />
      <button type="button" className="ghost" disabled={!game.editable || stake === 0}
        onClick={() => change(target, Math.max(0, stake - (added.current.pop() ?? stake)))}>되돌리기</button>
      <button type="button" className="ghost" disabled={!game.editable || stake === 0}
        onClick={() => { added.current = []; change(target, 0); }}>초기화</button>
    </div>

    <div className="table-actions">
      {phase === 'uncertain'
        ? <button type="button" className="primary" onClick={game.retry}>결과 다시 확인</button>
        : <button type="button" className="primary" disabled={!game.editable || Boolean(blocked)} onClick={deal}>
          {phase === 'sending' || phase === 'retrying' ? '딜 하는 중…' : '딜'}</button>}
      <span role="status" className="table-status">{game.message || status}</span>
    </div>
    </div>
    </div>

    <GameVoice id="bsq-voice-title" title="VOICE" talkLabel="누르고 말하기" mockLabel="가짜 응답 (“뱅커 오백”)"
      help="예: “뱅커 오백”(자리와 금액을 말하면 바로 딜), 조이는 중 “열어”·“바로 열어”"
      ready={game.editable || phase === 'squeezing'} capture={() => version.current} mockPhrase={() => '뱅커 오백'}
      apply={(transcript, ticket) => {
        if (phase === 'squeezing') {
          const open = parseOpenCommand(transcript);
          if (!open) return { message: '조이는 중이에요. “열어” 또는 “바로 열어”라고 말해 주세요.', applied: false };
          if (open === 'openNow') game.openNow(); else game.advance();
          return { message: open === 'openNow' ? '카드를 바로 열었어요.' : '한 단계 넘겼어요.', applied: true };
        }
        if (!game.editable) return { message: '지금은 베팅을 바꿀 수 없어요.', applied: false };
        if (ticket !== version.current) return { message: '말하는 동안 베팅이 바뀌어 적용하지 않았어요.', applied: false };
        const command = parseBetCommand(transcript);
        if (command.kind === 'reject') return { message: command.reason, applied: false };
        if (command.kind === 'clear') { added.current = []; change(target, 0); return { message: '베팅을 비웠어요.', applied: true }; }
        const nextTarget = command.target ?? target;
        const nextStake = command.stake ?? stake;
        added.current = [];
        change(nextTarget, nextStake);
        if (!command.start) return { message: '베팅을 바꿨어요. 딜을 누르거나 “시작”이라고 말해 주세요.', applied: true };
        if (!nextTarget || nextStake < 100 || nextStake > balance) return { message: '자리와 금액을 확인해 주세요.', applied: true };
        game.play((requestId, expectedRoundNo) => ({ requestId, target: nextTarget, stake: nextStake, expectedRoundNo }));
        return { message: '딜을 시작했어요.', applied: true };
      }} />

    {game.history.length > 0 && <div className="bead" aria-label="이번 접속의 승리 기록">
      <p className="label">BEAD PLATE · 이번 접속</p>
      <div className="bead-row">{game.history.map((side, i) => <span key={i} className={`bead-dot bead-${side.toLowerCase()}`}>{side[0]}</span>)}</div>
    </div>}
  </section>;
}

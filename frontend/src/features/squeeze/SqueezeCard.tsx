import { useEffect, useId, useRef, useState } from 'react';
import type { PointerEvent } from 'react';
import type { Card } from '../../shared/api/client';
import { cardFace } from '../../shared/cards';
import { isPicture, OPEN, pipLayout, pipsIn, sideArea, topArea } from './pips';
import type { Area, SqueezeStage } from './pips';
import { playSound } from '../../shared/sound/engine';
import { revealMs } from '../../shared/revealSpeed';

/** 끝까지 끄는 거리(px). 세로로 볼 때는 절반 넘게 끌고 놓으면 본 것으로 친다. */
const DRAG_PX = 120;
/** 버튼으로 세로로 볼 때 다시 가리기까지 보여 주는 시간. */
const PEEK_MS = 1_200;
/** 가로 단계 버튼 한 번에 여는 만큼. 세 번이면 끝까지 열린다. */
const STEP = 0.34;

/**
 * 직접 조이는 카드(2026-11-04 사용자 결정, 같은 날 흐름 수정). 카드 뒷면 위에 앞면을 보이는 영역만큼 겹쳐 그린다.
 * 세로: 아래로 끌어 윗줄을 살짝 보고, 놓으면 다시 가린 뒤 자동으로 옆으로 돌린다(onAdvance).
 * 가로: 아래로 끌수록 왼쪽 세로줄 → 가운데 → 전체가 열리고, 끝까지 열면 뒤집힌다(onOpenNow). 연 만큼은 놓아도 남는다.
 * "바로 열기"는 어느 때든 남은 과정을 건너뛴다. 모서리 숫자는 다 열어야 보인다.
 */
export function SqueezeCard({ card, stage, onAdvance, onOpenNow, label }: {
  card: Card; stage: SqueezeStage; onAdvance: () => void; onOpenNow: () => void; label: string;
}) {
  const clipId = useId();
  const face = cardFace(card);
  const open = stage === OPEN;
  const sideways = stage === 1;
  // drag: 지금 끄는 만큼(0~1). opened: 가로에서 지금까지 연 만큼. peeking: 버튼으로 세로로 보는 중.
  const [drag, setDrag] = useState(0);
  const [opened, setOpened] = useState(0);
  const [peeking, setPeeking] = useState(false);
  const start = useRef<number | null>(null);
  const dragged = useRef(0);
  const timer = useRef<number | null>(null);
  useEffect(() => () => { if (timer.current) clearTimeout(timer.current); }, []);
  useEffect(() => { setDrag(0); setOpened(0); setPeeking(false); }, [card, stage]);

  /** 세로로 본 뒤 다시 가리고 옆으로 돌린다. */
  const coverAndTurn = () => { setPeeking(false); setDrag(0); onAdvance(); };
  const peek = () => {
    if (peeking) return;
    setPeeking(true);
    timer.current = window.setTimeout(coverAndTurn, revealMs(PEEK_MS));
  };
  const openMore = (amount: number) => {
    if (amount >= 1) { onOpenNow(); return; }
    if (amount > opened) playSound('tension');
    setOpened(amount);
  };

  const down = (event: PointerEvent<HTMLDivElement>) => {
    if (open || peeking) return;
    start.current = event.clientY;
    event.currentTarget.setPointerCapture(event.pointerId);
  };
  const move = (event: PointerEvent<HTMLDivElement>) => {
    if (start.current === null) return;
    // 카드 윗부분을 보려면 아래로 끈다(옆으로 돌린 뒤에도 같다). 놓을 때는 마지막 값을 ref로 읽는다(같은 렌더에 놓아도 맞게).
    const next = Math.max(0, Math.min(1, (event.clientY - start.current) / DRAG_PX));
    // 끄는 동안 종이 문지르는 소리(같은 소리는 소리 장치가 0.08초에 한 번으로 줄인다).
    if (Math.abs(next - dragged.current) > 0.02) playSound('rub');
    dragged.current = next;
    setDrag(dragged.current);
  };
  const up = () => {
    if (start.current === null) return;
    start.current = null;
    const amount = dragged.current;
    dragged.current = 0;
    if (sideways) { openMore(Math.max(opened, amount >= 0.95 ? 1 : amount)); setDrag(0); return; }
    if (amount >= 0.5) coverAndTurn(); else setDrag(0);
  };

  let area: Area | null = null;
  if (open) area = { x: 0, y: 0, w: 100, h: 140 };
  else if (sideways) area = sideArea(Math.max(opened, drag));
  else if (peeking || drag > 0) area = topArea(peeking ? 1 : drag);
  const pips = pipLayout(card.rank);
  const counted = !open && area && area.w > 0 && area.h > 0 && !isPicture(card.rank) ? pipsIn(card.rank, area) : null;
  const hint = sideways
    ? '옆으로 돌렸어요 · 아래로 끌수록 더 열리고 끝까지 끌면 뒤집혀요'
    : peeking ? '윗줄 무늬를 보는 중 · 곧 가리고 옆으로 돌려요'
    : '카드를 아래로 끌거나 "세로로 살짝 보기"를 눌러 윗줄 무늬를 봐요';

  return <div className="sq-area">
    <p className="sq-label">{label}</p>
    <div className={`sq-card${sideways ? ' sq-sideways' : ''}${open ? ' sq-open' : ''}${face.red ? ' red' : ''}`}
      role="img" aria-label={open ? face.label : sideways ? '옆으로 돌린 조이는 카드' : '조이는 카드'}
      onPointerDown={down} onPointerMove={move} onPointerUp={up} onPointerCancel={up}>
      <svg viewBox="0 0 100 140" aria-hidden="true">
        <defs><clipPath id={clipId}>{area && <rect x={area.x} y={area.y} width={area.w} height={area.h} />}</clipPath></defs>
        <g clipPath={`url(#${clipId})`}>
          <rect className="sq-face" x="1" y="1" width="98" height="138" rx="8" />
          {isPicture(card.rank)
            ? <g className="sq-picture"><rect x="18" y="16" width="64" height="108" rx="4" />
              <rect x="24" y="22" width="52" height="96" rx="3" /><text x="50" y="76">{open ? face.rank : '♛'}</text></g>
            : pips.map((p, i) => <text key={i} className={`sq-pip${card.rank === 'ACE' ? ' sq-ace' : ''}`} x={p.x} y={p.y}
              transform={p.y > 70 ? `rotate(180 ${p.x} ${p.y})` : undefined}>{face.suit}</text>)}
          {open && <><text className="sq-index" x="9" y="18">{face.rank}</text><text className="sq-index-suit" x="9" y="30">{face.suit}</text>
            <text className="sq-index" x="91" y="122" transform="rotate(180 91 122)">{face.rank}</text></>}
        </g>
      </svg>
    </div>
    {!open && <>
      <p className="sq-hint" role="status">{hint}{counted !== null && ` · 보이는 무늬 ${counted}개`}</p>
      <div className="sq-actions">
        {sideways
          ? <button type="button" className="primary" onClick={() => openMore(opened + STEP)}>{opened + STEP >= 1 ? '끝까지 열기' : '더 열기'}</button>
          : <button type="button" className="primary" disabled={peeking} onClick={peek}>세로로 살짝 보기</button>}
        <button type="button" className="cancel" onClick={onOpenNow}>바로 열기</button>
      </div>
    </>}
  </div>;
}

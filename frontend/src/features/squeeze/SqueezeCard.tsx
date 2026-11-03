import { useId, useRef, useState } from 'react';
import type { PointerEvent } from 'react';
import type { Card } from '../../shared/api/client';
import { cardFace } from '../../shared/cards';
import { isPicture, OPEN, pipLayout, STAGE_ACTION, STAGE_AREA, STAGE_HINT, visiblePips } from './pips';
import type { SqueezeStage } from './pips';

/** 끌어서 다음 단계로 넘기는 거리(px). 절반 넘게 끌고 놓으면 넘어간다. */
const DRAG_PX = 90;

/** 다음 단계 영역을 progress(0~1)만큼만 연 모양. 1·3단계는 위에서 아래로, 2단계는 왼쪽에서 오른쪽으로 넓어진다. */
function partial(next: SqueezeStage, progress: number) {
  const area = STAGE_AREA[next];
  if (next === 2) return { ...area, w: area.w * progress };
  if (next === OPEN) return { ...area, h: area.h * progress };
  return { ...area, h: area.h * progress };
}

/**
 * 직접 조이는 카드(2026-11-04 사용자 결정). 카드 뒷면 위에 앞면을 단계마다 보이는 영역만큼 겹쳐 그린다.
 * 2단계(가로로 보기)에서는 카드를 옆으로 돌려 왼쪽 세로줄이 위로 오게 한다. 모서리 숫자는 다 열어야 보인다.
 * 카드를 끌거나 단계 버튼을 눌러 넘기고, "바로 열기"는 어느 단계에서든 남은 단계를 건너뛴다.
 */
export function SqueezeCard({ card, stage, onAdvance, onOpenNow, label }: {
  card: Card; stage: SqueezeStage; onAdvance: () => void; onOpenNow: () => void; label: string;
}) {
  const clipId = useId();
  const face = cardFace(card);
  const [progress, setProgress] = useState(0);
  const drag = useRef<{ x: number; y: number } | null>(null);
  const next = Math.min(stage + 1, OPEN) as SqueezeStage;
  const open = stage === OPEN;
  // 2단계는 카드가 옆으로 돌아가 있으므로 끄는 방향도 옆이다.
  const sideways = next === 2;

  const down = (event: PointerEvent<HTMLDivElement>) => {
    if (open) return;
    drag.current = { x: event.clientX, y: event.clientY };
    event.currentTarget.setPointerCapture(event.pointerId);
  };
  const move = (event: PointerEvent<HTMLDivElement>) => {
    if (!drag.current) return;
    const distance = sideways ? Math.abs(event.clientX - drag.current.x) : drag.current.y - event.clientY;
    setProgress(Math.max(0, Math.min(1, distance / DRAG_PX)));
  };
  const up = () => {
    if (!drag.current) return;
    drag.current = null;
    if (progress >= 0.5) onAdvance();
    setProgress(0);
  };

  const areas = ([1, 2, 3, OPEN] as SqueezeStage[]).filter((s) => s <= stage).map((s) => STAGE_AREA[s]);
  if (!open && progress > 0) areas.push(partial(next, progress));
  const pips = pipLayout(card.rank);
  const counted = !open && stage > 0 && !isPicture(card.rank) ? visiblePips(card.rank, stage) : null;

  return <div className="sq-area">
    <p className="sq-label">{label}</p>
    <div className={`sq-card sq-stage-${stage}${stage === 2 ? ' sq-sideways' : ''}${face.red ? ' red' : ''}`}
      role="img" aria-label={open ? face.label : `조이는 카드 · ${stage}단계`}
      onPointerDown={down} onPointerMove={move} onPointerUp={up} onPointerCancel={up}>
      <svg viewBox="0 0 100 140" aria-hidden="true">
        <defs><clipPath id={clipId}>{areas.map((a, i) => <rect key={i} x={a.x} y={a.y} width={a.w} height={a.h} />)}</clipPath></defs>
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
      <p className="sq-hint" role="status">{STAGE_HINT[stage]}{counted !== null && ` · 보이는 무늬 ${counted}개`}</p>
      <div className="sq-actions">
        <button type="button" className="primary" onClick={onAdvance}>{STAGE_ACTION[stage as Exclude<SqueezeStage, 4>]}</button>
        <button type="button" className="cancel" onClick={onOpenNow}>바로 열기</button>
      </div>
    </>}
  </div>;
}

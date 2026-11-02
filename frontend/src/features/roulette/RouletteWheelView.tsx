import { useEffect, useRef, useState } from 'react';
import { WHEEL_ORDER, color } from './board';

const SLICE = 360 / WHEEL_ORDER.length;
const R = 100;
const point = (deg: number, r: number) => {
  const rad = (deg - 90) * Math.PI / 180;
  return `${(R + r * Math.cos(rad)).toFixed(2)} ${(R + r * Math.sin(rad)).toFixed(2)}`;
};
const wedge = (i: number) => {
  const a = i * SLICE - SLICE / 2;
  return `M ${point(a, 96)} A 96 96 0 0 1 ${point(a + SLICE, 96)} L ${point(a + SLICE, 62)} A 62 62 0 0 0 ${point(a, 62)} Z`;
};

/**
 * 유럽식 휠. number가 바뀌면 몇 바퀴 돈 뒤 그 칸이 위쪽 표시 아래에 멈춘다.
 * 회전 시간은 styles.css의 .wheel-disc transition(useRoulette의 ROLL_MS)과 같다.
 */
export function RouletteWheelView({ number, roundNo, rolling }: { number: number | null; roundNo: number; rolling: boolean }) {
  const [angle, setAngle] = useState(0);
  const last = useRef<number | null>(null);
  useEffect(() => {
    if (number === null || last.current === roundNo) return;
    last.current = roundNo;
    const target = -WHEEL_ORDER.indexOf(number) * SLICE;
    // 지금 각도에서 시계 방향으로 5바퀴 이상 돈 뒤 목표 칸에 선다.
    setAngle((current) => current - 360 * 5 - (((current - target) % 360) + 360) % 360);
  }, [number, roundNo]);

  return <div className={`wheel${rolling ? ' rolling' : ''}`} role="img"
    aria-label={number === null ? '룰렛 휠' : rolling ? '휠이 돌아가는 중' : `휠 결과 ${number}`}>
    <span className="wheel-pointer" aria-hidden="true" />
    <svg viewBox="0 0 200 200" className="wheel-disc" style={{ transform: `rotate(${angle}deg)` }} aria-hidden="true">
      <circle cx={R} cy={R} r={99} className="wheel-rim" />
      {WHEEL_ORDER.map((n, i) => <g key={n}>
        <path d={wedge(i)} className={`pocket pocket-${color(n).toLowerCase()}${!rolling && n === number ? ' hit' : ''}`} />
        <text x={R} y={R - 80} className="pocket-number" transform={`rotate(${i * SLICE} ${R} ${R})`}>{n}</text>
      </g>)}
      <circle cx={R} cy={R} r={60} className="wheel-hub" />
      <circle cx={R} cy={R} r={14} className="wheel-cap" />
    </svg>
    <div className="wheel-result" aria-hidden="true">
      {number !== null && !rolling ? <b className={`result-${color(number).toLowerCase()}`}>{number}</b> : <span>{rolling ? '…' : '?'}</span>}
    </div>
  </div>;
}

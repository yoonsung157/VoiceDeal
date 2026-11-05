import { useState } from 'react';
import type { CSSProperties } from 'react';
import { CHIP_VALUES, chipLabel } from './chips';
import type { ChipValue } from './chips';
import { playSound } from '../../shared/sound/engine';
import { chipLevel } from '../../shared/sound/recipes';

interface Flight { id: number; value: ChipValue; left: number; top: number; dx: number; dy: number }
let nextFlightId = 0;
const reducedMotion = () => window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false;

export function Chip({ value, mini = false }: { value: ChipValue; mini?: boolean }) {
  return <span className={`chip chip-${value}${mini ? ' mini' : ''}`} aria-hidden="true">{mini ? null : chipLabel(value)}</span>;
}

/**
 * 칩 버튼 줄. 칩을 누르면 금액을 더하고, 같은 칩이 버튼 자리에서 베팅 자리(target)까지 날아간다.
 * 금액은 누른 즉시 더해 두고 날아가는 칩은 연출만 한다(도착 전에 시작해도 금액이 어긋나지 않게).
 */
export function ChipRack({ disabled, target, onAdd, values = CHIP_VALUES }: {
  disabled: boolean; target: () => HTMLElement | null; onAdd: (value: ChipValue) => boolean; values?: readonly ChipValue[];
}) {
  const [flights, setFlights] = useState<Flight[]>([]);

  const throwChip = (value: ChipValue, from: HTMLElement) => {
    if (!onAdd(value)) return;
    playSound('chip', chipLevel(value));
    if (reducedMotion()) return;
    const to = target()?.getBoundingClientRect();
    if (!to) return;
    const start = from.getBoundingClientRect();
    const id = ++nextFlightId;
    setFlights((list) => [...list, {
      id, value, left: start.left, top: start.top,
      dx: to.left + to.width / 2 - (start.left + start.width / 2), dy: to.top + to.height / 2 - (start.top + start.height / 2),
    }]);
  };
  const land = (id: number) => setFlights((list) => list.filter((f) => f.id !== id));

  return <>
    {values.map((value) => <button key={value} type="button" className="chip-button" disabled={disabled}
      aria-label={`${value.toLocaleString('ko-KR')}칩 올리기`} onClick={(e) => throwChip(value, e.currentTarget)}>
      <Chip value={value} />
    </button>)}
    {flights.map((f) => <span key={f.id} className="chip-flight" onAnimationEnd={() => land(f.id)}
      style={{ left: f.left, top: f.top, '--dx': `${f.dx}px`, '--dy': `${f.dy}px` } as CSSProperties}>
      <Chip value={f.value} />
    </span>)}
  </>;
}

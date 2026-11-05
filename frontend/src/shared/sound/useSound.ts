import { useEffect, useRef } from 'react';
import { playSound } from './engine';
import type { SoundName } from './recipes';

/**
 * 화면에 보이는 값이 바뀐 순간에 소리를 내는 훅들. 게임 타이머 대신 화면 값을 따라가므로 소리가 늘 보이는 것과 같은 때 난다.
 * 처음 그릴 때(새로고침해 이어 보기)는 소리를 내지 않는다.
 */

/** count가 늘 때마다 한 번(카드가 한 장 더 보임 등). resetKey가 바뀌면(새 판) 늘어난 것으로 치지 않고 기준만 다시 잡는다. */
export function useGrowSound(count: number, name: SoundName, resetKey?: unknown, level = 0) {
  const last = useRef<{ count: number; key: unknown } | null>(null);
  useEffect(() => {
    const before = last.current;
    last.current = { count, key: resetKey };
    if (before && before.key === resetKey && count > before.count) playSound(name, level);
  }, [count, resetKey, name, level]);
}

/** key가 새 값이 되면 한 번(결과가 화면에 뜸 등). null이면 아무것도 안 하고, 처음 그릴 때 이미 있던 값에는 내지 않는다. */
export function useKeySound(key: string | number | null | undefined, name: SoundName | null, level = 0) {
  const last = useRef<{ key: string | number | null | undefined } | null>(null);
  useEffect(() => {
    const before = last.current;
    last.current = { key };
    if (before && key != null && key !== before.key && name) playSound(name, level);
  }, [key, name, level]);
}

/** value가 바뀌어 새 값이 되면 그 값에 맞는 소리(단계에 들어감 등). */
export function useEnterSound<V extends string>(value: V | null | undefined, sounds: Partial<Record<V, SoundName>>, level = 0) {
  const last = useRef<{ value: V | null | undefined } | null>(null);
  useEffect(() => {
    const before = last.current;
    last.current = { value };
    if (before && value != null && value !== before.value) {
      const name = sounds[value];
      if (name) playSound(name, level);
    }
    // sounds는 화면마다 고정된 표라 의존성에서 뺀다.
  }, [value, level]);
}

/** 정해진 간격으로 같은 소리를 여러 번(카드 여러 장을 차례로 뒤집기 등). 돌려준 함수로 남은 소리를 취소한다. */
export function playSequence(name: SoundName, count: number, gapMs: number, firstMs = 0): () => void {
  const timers = Array.from({ length: Math.max(0, count) }, (_, i) => window.setTimeout(() => playSound(name), firstMs + i * gapMs));
  return () => timers.forEach(clearTimeout);
}

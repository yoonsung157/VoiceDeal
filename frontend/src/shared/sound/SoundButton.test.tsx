// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import type { Storage } from '../storage';
import { SoundEngine } from './engine';
import { SOUND_KEY } from './settings';

import { SoundButton } from './SoundButton';

afterEach(cleanup);

function engine() {
  const data: Record<string, string> = {};
  const storage: Storage = { get: (k) => data[k] ?? null, set: (k, v) => { data[k] = v; }, remove: (k) => { delete data[k]; } };
  return { engine: new SoundEngine({ ready: () => true, unlock: () => {}, render: () => {} }, storage), data };
}

it('켜짐·볼륨을 보이고, 끄면 아이콘과 저장값이 바뀐다', () => {
  const { engine: e, data } = engine();
  render(<SoundButton engine={e} />);
  const button = screen.getByRole('button', { name: '소리 설정 (켜짐, 60%)' });
  fireEvent.click(button);
  expect(screen.getByRole('dialog', { name: '소리 설정' })).toBeTruthy();
  fireEvent.click(screen.getByRole('checkbox', { name: '소리' }));
  expect(screen.getByRole('button', { name: '소리 설정 (꺼짐)' }).textContent).toBe('🔇');
  expect(JSON.parse(data[SOUND_KEY]).on).toBe(false);
  // 꺼져 있으면 볼륨·종류는 바꿀 수 없다.
  expect((screen.getByRole('slider') as HTMLInputElement).disabled).toBe(true);
});

it('볼륨과 효과음·알림음을 따로 바꾼다', () => {
  const { engine: e } = engine();
  render(<SoundButton engine={e} />);
  fireEvent.click(screen.getByRole('button', { name: /소리 설정/ }));
  fireEvent.change(screen.getByRole('slider'), { target: { value: '30' } });
  fireEvent.click(screen.getByRole('checkbox', { name: '효과음' }));
  expect(e.current).toMatchObject({ volume: 0.3, effects: false, alerts: true });
  expect(screen.getByRole('button', { name: '소리 설정 (켜짐, 30%)' })).toBeTruthy();
});

it('바깥을 누르거나 Esc를 누르면 닫힌다', () => {
  const { engine: e } = engine();
  render(<SoundButton engine={e} />);
  const button = screen.getByRole('button', { name: /소리 설정/ });
  fireEvent.click(button);
  fireEvent.keyDown(document, { key: 'Escape' });
  expect(screen.queryByRole('dialog')).toBeNull();
  fireEvent.click(button);
  fireEvent.pointerDown(document.body);
  expect(screen.queryByRole('dialog')).toBeNull();
});

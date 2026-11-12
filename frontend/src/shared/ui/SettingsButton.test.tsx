// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import type { Storage } from '../storage';
import { SoundEngine } from '../sound/engine';
import { SOUND_KEY } from '../sound/settings';

import { REVEAL_SPEED_KEY, RevealSettings } from '../revealSpeed';
import { SettingsButton } from './SettingsButton';

afterEach(cleanup);

function engine() {
  const data: Record<string, string> = {};
  const storage: Storage = { get: (k) => data[k] ?? null, set: (k, v) => { data[k] = v; }, remove: (k) => { delete data[k]; } };
  return { engine: new SoundEngine({ ready: () => true, unlock: () => {}, render: () => {} }, storage), data };
}

it('켜짐·볼륨을 보이고, 끄면 아이콘과 저장값이 바뀐다', () => {
  const { engine: e, data } = engine();
  render(<SettingsButton engine={e} />);
  const button = screen.getByRole('button', { name: '설정 (소리 켜짐, 60%)' });
  fireEvent.click(button);
  expect(screen.getByRole('dialog', { name: '설정' })).toBeTruthy();
  fireEvent.click(screen.getByRole('checkbox', { name: '소리' }));
  expect(screen.getByRole('button', { name: '설정 (소리 꺼짐)' }).textContent).toBe('⚙🔇');
  expect(JSON.parse(data[SOUND_KEY]).on).toBe(false);
  // 꺼져 있으면 볼륨·종류는 바꿀 수 없다.
  expect((screen.getByRole('slider') as HTMLInputElement).disabled).toBe(true);
});

it('볼륨과 효과음·알림음을 따로 바꾼다', () => {
  const { engine: e } = engine();
  render(<SettingsButton engine={e} />);
  fireEvent.click(screen.getByRole('button', { name: /^설정/ }));
  fireEvent.change(screen.getByRole('slider'), { target: { value: '30' } });
  fireEvent.click(screen.getByRole('checkbox', { name: '효과음' }));
  expect(e.current).toMatchObject({ volume: 0.3, effects: false, alerts: true });
  expect(screen.getByRole('button', { name: '설정 (소리 켜짐, 30%)' })).toBeTruthy();
});

it('바깥을 누르거나 Esc를 누르면 닫힌다', () => {
  const { engine: e } = engine();
  render(<SettingsButton engine={e} />);
  const button = screen.getByRole('button', { name: /^설정/ });
  fireEvent.click(button);
  fireEvent.keyDown(document, { key: 'Escape' });
  expect(screen.queryByRole('dialog')).toBeNull();
  fireEvent.click(button);
  fireEvent.pointerDown(document.body);
  expect(screen.queryByRole('dialog')).toBeNull();
});

it('로그인하면 튜토리얼 다시 보기가 있고, 누르면 창을 닫고 튜토리얼을 연다', () => {
  const { engine: e } = engine();
  const onTutorial = vi.fn();
  render(<SettingsButton engine={e} onTutorial={onTutorial} />);
  fireEvent.click(screen.getByRole('button', { name: /^설정/ }));
  fireEvent.click(screen.getByRole('button', { name: '튜토리얼 다시 보기' }));
  expect(onTutorial).toHaveBeenCalledTimes(1);
  expect(screen.queryByRole('dialog')).toBeNull();
});

it('로그인 전에는 소리 설정만 보인다', () => {
  const { engine: e } = engine();
  render(<SettingsButton engine={e} />);
  fireEvent.click(screen.getByRole('button', { name: /^설정/ }));
  expect(screen.getByRole('checkbox', { name: '소리' })).toBeTruthy();
  expect(screen.queryByRole('button', { name: '튜토리얼 다시 보기' })).toBeNull();
});

it('음성 계속 켜두기를 켜고 끄며, 인식을 지원하지 않으면 막아 둔다', async () => {
  const { VoiceSettings } = await import('../../features/voice/alwaysOn');
  const data: Record<string, string> = {};
  const voice = new VoiceSettings({ get: (k) => data[k] ?? null, set: (k, v) => { data[k] = v; }, remove: (k) => { delete data[k]; } });
  const { unmount } = render(<SettingsButton engine={engine().engine} voice={voice} voiceSupported />);
  fireEvent.click(screen.getByRole('button', { name: /설정/ }));
  const box = screen.getByRole('checkbox', { name: '음성 계속 켜두기' }) as HTMLInputElement;
  expect(box.checked).toBe(false);
  fireEvent.click(box);
  expect(voice.alwaysOn).toBe(true);
  expect((screen.getByRole('checkbox', { name: '음성 계속 켜두기' }) as HTMLInputElement).checked).toBe(true);
  unmount();
  render(<SettingsButton engine={engine().engine} voice={voice} voiceSupported={false} />);
  fireEvent.click(screen.getByRole('button', { name: /설정/ }));
  expect((screen.getByRole('checkbox', { name: '음성 계속 켜두기' }) as HTMLInputElement).disabled).toBe(true);
  expect(screen.getByText(/지원하지 않아요/)).toBeTruthy();
});

it('연출 속도를 보통·빠르게·즉시 중에서 고르고 저장한다', () => {
  const { engine: e } = engine();
  const data: Record<string, string> = {};
  const reveal = new RevealSettings({ get: (k) => data[k] ?? null, set: (k, v) => { data[k] = v; }, remove: (k) => { delete data[k]; } });
  render(<SettingsButton engine={e} reveal={reveal} />);
  fireEvent.click(screen.getByRole('button', { name: /^설정/ }));
  expect((screen.getByRole('radio', { name: '보통' }) as HTMLInputElement).checked).toBe(true);
  fireEvent.click(screen.getByRole('radio', { name: '즉시' }));
  expect(data[REVEAL_SPEED_KEY]).toBe('instant');
  expect((screen.getByRole('radio', { name: '즉시' }) as HTMLInputElement).checked).toBe(true);
  fireEvent.click(screen.getByRole('radio', { name: '보통' }));
  expect(data[REVEAL_SPEED_KEY]).toBeUndefined();
});

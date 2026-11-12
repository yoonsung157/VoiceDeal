import { expect, it, vi } from 'vitest';
import type { Storage } from '../../shared/storage';
import { ALWAYS_ON_KEY, VoiceSettings } from './alwaysOn';

function memory() {
  const data: Record<string, string> = {};
  const storage: Storage = { get: (k) => data[k] ?? null, set: (k, v) => { data[k] = v; }, remove: (k) => { delete data[k]; } };
  return { storage, data };
}

it('계속 켜두기 설정을 저장하고 바뀌면 알린다', () => {
  const { storage, data } = memory();
  const settings = new VoiceSettings(storage);
  const changed = vi.fn();
  settings.subscribe(changed);
  expect(settings.alwaysOn).toBe(false);
  settings.setAlwaysOn(true);
  expect(data[ALWAYS_ON_KEY]).toBe('1');
  expect(new VoiceSettings(storage).alwaysOn).toBe(true);
  settings.setAlwaysOn(false);
  expect(data[ALWAYS_ON_KEY]).toBeUndefined();
  expect(changed).toHaveBeenCalledTimes(2);
});

it('게임 음성 칸이 붙어 있는 동안만 마이크 주인이 게임이다(두 번 떼도 한 번만 센다)', () => {
  const settings = new VoiceSettings(memory().storage);
  const first = settings.claimGameVoice();
  const second = settings.claimGameVoice();
  expect(settings.gameVoiceActive).toBe(true);
  first(); first();
  expect(settings.gameVoiceActive).toBe(true);
  second();
  expect(settings.gameVoiceActive).toBe(false);
});

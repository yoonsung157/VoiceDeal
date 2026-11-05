import type { Storage } from '../storage';

/** 소리 설정. on이 꺼지면 모두 끈다. 효과음·배경음·알림음(포커 차례 등)은 따로 끌 수 있다. */
export interface SoundSettings { on: boolean; volume: number; effects: boolean; music: boolean; alerts: boolean }

/** 2026-11-05 사용자 결정: 기본 켬·볼륨 60%, 배경음은 기본 끔. */
export const DEFAULT_SOUND: SoundSettings = { on: true, volume: 0.6, effects: true, music: false, alerts: true };
export const SOUND_KEY = 'voicedeal.sound';

const clampVolume = (value: unknown) => typeof value === 'number' && Number.isFinite(value) ? Math.min(1, Math.max(0, value)) : DEFAULT_SOUND.volume;
const flag = (value: unknown, fallback: boolean) => typeof value === 'boolean' ? value : fallback;

/** 저장된 값을 읽는다. 없거나 망가졌으면 기본값, 일부만 있으면 나머지는 기본값. */
export function readSoundSettings(storage: Storage): SoundSettings {
  let raw: unknown = null;
  try { raw = JSON.parse(storage.get(SOUND_KEY) ?? 'null'); } catch { /* 망가진 값은 기본값으로 */ }
  if (typeof raw !== 'object' || raw === null) return { ...DEFAULT_SOUND };
  const v = raw as Record<string, unknown>;
  return {
    on: flag(v.on, DEFAULT_SOUND.on), volume: clampVolume(v.volume), effects: flag(v.effects, DEFAULT_SOUND.effects),
    music: flag(v.music, DEFAULT_SOUND.music), alerts: flag(v.alerts, DEFAULT_SOUND.alerts),
  };
}

export function writeSoundSettings(storage: Storage, settings: SoundSettings) {
  storage.set(SOUND_KEY, JSON.stringify({ ...settings, volume: clampVolume(settings.volume) }));
}

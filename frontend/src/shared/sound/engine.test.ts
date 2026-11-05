import { expect, it } from 'vitest';
import type { Storage } from '../storage';
import { LISTENING_GAIN, REPEAT_MS, SoundEngine } from './engine';
import type { SoundOutput } from './engine';
import { RECIPES, chipLevel } from './recipes';
import type { Part } from './recipes';
import { DEFAULT_SOUND, SOUND_KEY, readSoundSettings } from './settings';
import { MUSIC_GAIN, musicFor } from './music';

function memory(initial: Record<string, string> = {}): Storage & { data: Record<string, string> } {
  const data = { ...initial };
  return { data, get: (k) => data[k] ?? null, set: (k, v) => { data[k] = v; }, remove: (k) => { delete data[k]; } };
}

function setup({ hidden = false, ready = true, stored }: { hidden?: boolean; ready?: boolean; stored?: object } = {}) {
  const played: { parts: Part[]; gain: number }[] = [];
  let unlocked = 0;
  const output: SoundOutput = { ready: () => ready, unlock: () => { unlocked++; }, render: (parts, gain) => { played.push({ parts, gain }); } };
  let clock = 1000;
  const storage = memory(stored ? { [SOUND_KEY]: JSON.stringify(stored) } : {});
  const state = { hidden };
  const engine = new SoundEngine(output, storage, () => clock, () => state.hidden);
  return { engine, played, storage, state, unlocks: () => unlocked, tick: (ms: number) => { clock += ms; } };
}

it('기본은 켬·볼륨 60%·배경음 끔이고, 망가진 저장값은 기본값으로 읽는다', () => {
  expect(DEFAULT_SOUND).toEqual({ on: true, volume: 0.6, effects: true, music: false, alerts: true });
  expect(readSoundSettings(memory({ [SOUND_KEY]: '{망가짐' }))).toEqual(DEFAULT_SOUND);
  expect(readSoundSettings(memory({ [SOUND_KEY]: JSON.stringify({ on: false, volume: 7 }) }))).toEqual({ ...DEFAULT_SOUND, on: false, volume: 1 });
});

it('설정 볼륨으로 소리를 내고, 바꾼 설정은 저장되고 듣는 쪽에 알려진다', () => {
  const { engine, played, storage } = setup();
  expect(engine.play('chip', 2)).toBe(true);
  expect(played[0].gain).toBeCloseTo(0.6);
  const seen: boolean[] = [];
  engine.subscribe((s) => seen.push(s.on));
  engine.update({ on: false });
  expect(seen).toEqual([false]);
  expect(JSON.parse(storage.data[SOUND_KEY]).on).toBe(false);
  expect(engine.play('payout')).toBe(false);
});

it('효과음을 끄면 효과음·음성 신호가 모두 안 난다', () => {
  const { engine, played } = setup({ stored: { effects: false } });
  expect(engine.play('chip')).toBe(false);
  expect(engine.play('voiceOk')).toBe(false);
  expect(played).toHaveLength(0);
});

it('같은 소리는 REPEAT_MS 안에 한 번만, 다른 소리는 바로 난다', () => {
  const { engine, played, tick } = setup();
  expect(engine.play('chip')).toBe(true);
  tick(REPEAT_MS - 1);
  expect(engine.play('chip')).toBe(false);
  expect(engine.play('rejected')).toBe(true);
  tick(1);
  expect(engine.play('chip')).toBe(true);
  expect(played).toHaveLength(3);
});

it('누르고 말하기가 듣는 동안은 음성 신호만 나고, 풀리면 다시 난다', () => {
  const { engine, tick } = setup();
  const release = engine.holdForVoice();
  expect(engine.play('payout')).toBe(false);
  expect(engine.play('voiceStart')).toBe(true);
  release(); release();
  tick(REPEAT_MS);
  expect(engine.play('payout')).toBe(true);
});

it('상시 듣기 중에는 효과음만 절반 크기로 낸다', () => {
  const { engine, played } = setup();
  engine.setListening(true);
  engine.play('chip');
  engine.play('voiceOk');
  expect(played[0].gain).toBeCloseTo(0.6 * LISTENING_GAIN);
  expect(played[1].gain).toBeCloseTo(0.6);
});

it('탭이 가려져 있으면 효과음을 내지 않는다', () => {
  const { engine, state } = setup({ hidden: true });
  expect(engine.play('payout')).toBe(false);
  state.hidden = false;
  expect(engine.play('payout')).toBe(true);
});

it('소리 장치가 아직 켜지지 않았으면 내지 않고, 첫 누름·키 입력에 켠다', () => {
  const { engine, played, unlocks } = setup({ ready: false });
  expect(engine.play('chip')).toBe(false);
  expect(played).toHaveLength(0);
  const handlers: Record<string, () => void> = {};
  const target = { addEventListener: (type: string, h: () => void) => { handlers[type] = h; }, removeEventListener: (type: string) => { delete handlers[type]; } };
  const detach = engine.attach(target as unknown as Window);
  handlers.pointerdown(); handlers.keydown();
  expect(unlocks()).toBe(2);
  detach();
  expect(Object.keys(handlers)).toHaveLength(0);
});

it('모든 소리 정의가 들을 수 있는 범위·짧은 길이 안에 있다', () => {
  for (const [name, recipe] of Object.entries(RECIPES)) {
    for (const level of [0, 1, 2, 3]) {
      const parts = recipe.parts(level);
      expect(parts.length, name).toBeGreaterThan(0);
      for (const part of parts) {
        expect(part.g, name).toBeGreaterThan(0); expect(part.g, name).toBeLessThanOrEqual(1);
        expect(part.t + part.d, name).toBeLessThanOrEqual(1.5);
        if (part.kind === 'tone') { expect(part.f, name).toBeGreaterThanOrEqual(60); expect(part.f, name).toBeLessThanOrEqual(6000); }
      }
    }
  }
  expect([100, 500, 1_000, 5_000, 10_000, 50_000, 100_000].map(chipLevel)).toEqual([0, 0, 1, 1, 2, 3, 3]);
});

it('배경음은 기본으로 꺼져 있고, 켜면 화면 테마의 마디를 내며 음성 인식·가려진 탭에서는 쉰다', async () => {
  const { engine, played, state } = setup();
  engine.setMusic('lounge');
  expect(engine.playBar()).toBe(false);
  engine.update({ music: true });
  expect(engine.playBar()).toBe(true);
  expect(played.at(-1)!.gain).toBeCloseTo(0.6 * MUSIC_GAIN);
  const release = engine.holdForVoice();
  expect(engine.playBar()).toBe(false);
  release();
  engine.setListening(true);
  expect(engine.playBar()).toBe(false);
  engine.setListening(false);
  state.hidden = true;
  expect(engine.playBar()).toBe(false);
  state.hidden = false;
  engine.setMusic(null);
  expect(engine.playBar()).toBe(false);
});

it('화면 경로마다 배경음 테마가 정해져 있고, 크래시·경주·관리자에는 없다', () => {
  expect(['home', 'baccarat', 'slot', 'holdem', 'crash', 'raccoon-race', 'admin'].map(musicFor))
    .toEqual(['lounge', 'cards', 'machines', 'poker', null, null, null]);
});

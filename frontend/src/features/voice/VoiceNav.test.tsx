// @vitest-environment jsdom
import { act, cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { Storage } from '../../shared/storage';
import { ContinuousListener } from './continuous';
import type { ListenState } from './continuous';
import type { BrowserRecognition } from './inputs';
import { VoiceSettings } from './alwaysOn';
import type { NavCommand } from './navCommand';
import { VoiceNav } from './VoiceNav';

class FakeRecognition implements BrowserRecognition {
  static all: FakeRecognition[] = [];
  lang = ''; continuous = false; interimResults = true;
  onstart: (() => void) | null = null;
  onresult: BrowserRecognition['onresult'] = null;
  onerror: ((event: { error: string }) => void) | null = null;
  onend: (() => void) | null = null;
  started = false; aborted = false;
  constructor() { FakeRecognition.all.push(this); }
  start() { this.started = true; this.onstart?.(); }
  stop() { this.onend?.(); }
  abort() { this.aborted = true; }
  say(text: string) {
    const results = [Object.assign([{ transcript: text }], { isFinal: true })];
    this.onresult?.({ resultIndex: 0, results: Object.assign(results, { length: 1 }) } as never);
  }
}
const live = () => FakeRecognition.all.filter((r) => r.started && !r.aborted);

function setup(alwaysOn: boolean) {
  const data: Record<string, string> = {};
  const storage: Storage = { get: (k) => data[k] ?? null, set: (k, v) => { data[k] = v; }, remove: (k) => { delete data[k]; } };
  const settings = new VoiceSettings(storage);
  settings.setAlwaysOn(alwaysOn);
  const run = vi.fn(async (command: NavCommand) => ({ message: command.kind === 'go' ? `${command.label} 이동` : '잔액 10칩', applied: true }));
  const createListener = (heard: (t: string) => void, state: (s: ListenState) => void) => new ContinuousListener(heard, state, FakeRecognition, null);
  render(<VoiceNav isAdmin={false} signedIn settings={settings} run={run} supported createListener={createListener} />);
  return { settings, run };
}

beforeEach(() => { FakeRecognition.all = []; });
afterEach(cleanup);

it('설정이 꺼져 있으면 계속 듣지 않고 누르고 말하기 버튼만 있다', () => {
  setup(false);
  expect(live()).toHaveLength(0);
  expect(screen.getByRole('button', { name: '누르는 동안 말하기 (화면 이동·잔액)' })).toBeTruthy();
});

it('계속 켜두기면 바로 듣고, 알아들은 이동·잔액 명령을 실행하며 못 알아들은 말은 조용히 넘긴다', async () => {
  const { run } = setup(true);
  expect(live()).toHaveLength(1);
  expect(live()[0]).toMatchObject({ lang: 'ko-KR', continuous: true });
  await act(async () => { live()[0].say('상점 가자'); });
  expect(run).toHaveBeenLastCalledWith({ kind: 'go', route: 'shop', label: '상점' });
  expect(await screen.findByText('상점 이동')).toBeTruthy();
  await act(async () => { live()[0].say('오늘 날씨 좋다'); });
  expect(run).toHaveBeenCalledTimes(1);
  await act(async () => { live()[0].say('내 잔액 얼마야'); });
  expect(run).toHaveBeenLastCalledWith({ kind: 'balance' });
});

it('게임 음성 칸이 붙으면 쉬고, 떨어지면 다시 듣는다. 설정을 끄면 멈춘다', () => {
  const { settings } = setup(true);
  expect(live()).toHaveLength(1);
  let release = () => {};
  act(() => { release = settings.claimGameVoice(); });
  expect(live()).toHaveLength(0);
  act(() => release());
  expect(live()).toHaveLength(1);
  act(() => settings.setAlwaysOn(false));
  expect(live()).toHaveLength(0);
});

it('인식을 지원하지 않으면 아무것도 그리지 않는다', () => {
  const { container } = render(<VoiceNav isAdmin={false} signedIn={false} supported={false} />);
  expect(container.innerHTML).toBe('');
});

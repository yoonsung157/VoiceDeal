// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, expect, it, vi } from 'vitest';
import { GameVoice } from './GameVoice';
import type { VoiceResult } from './GameVoice';

afterEach(cleanup);

const base = { id: 'test-voice', title: 'VOICE PLAY', talkLabel: '누르고 말하기', mockLabel: '가짜 응답', help: '예: “시작”' };
// 개발 서버(테스트 포함)에서만 보이는 직접 입력으로 들은 문장을 흉내 낸다.
function type(text: string) {
  const input = screen.getByLabelText('개발용 인식 문장 직접 입력');
  fireEvent.change(input, { target: { value: text } });
  fireEvent.submit(input.closest('form')!);
}

it('들은 문장을 누른 순간의 표식과 함께 적용하고 결과를 보여준다', () => {
  const apply = vi.fn((): VoiceResult => ({ message: '히트 요청을 보냈어요.', applied: true }));
  render(<GameVoice {...base} ready capture={() => 7} apply={apply} />);
  type('히트');
  expect(apply).toHaveBeenCalledWith('히트', 7);
  expect(screen.getByText('“히트”')).toBeTruthy();
  expect(screen.getByText('히트 요청을 보냈어요.')).toBeTruthy();
  expect(screen.getByText('직접 입력')).toBeTruthy();
});

it('적용하지 않은 결과는 거절 모양으로 보여준다', () => {
  const { container } = render(<GameVoice {...base} ready capture={() => 1} apply={() => ({ message: '지금은 할 수 없는 행동이에요.', applied: false })} />);
  type('스플릿');
  expect(container.querySelector('.voice-candidate.rejected')).toBeTruthy();
});

it('null 표식도 그대로 넘긴다(방이 없을 때의 멀티 게임 표식)', () => {
  const apply = vi.fn((): VoiceResult => ({ message: '방이 없어요.', applied: false }));
  render(<GameVoice<null> {...base} ready capture={() => null} apply={apply} />);
  type('콜');
  expect(apply).toHaveBeenCalledWith('콜', null);
});

it('받을 수 없는 때는 입력을 막고 적용하지 않는다', () => {
  const apply = vi.fn((): VoiceResult => ({ message: '', applied: true }));
  render(<GameVoice {...base} ready={false} capture={() => 1} apply={apply} />);
  const input = screen.getByLabelText('개발용 인식 문장 직접 입력') as HTMLInputElement;
  expect(input.disabled).toBe(true);
  type('히트');
  expect(apply).not.toHaveBeenCalled();
});

it('follow는 바뀐 금액이 반영된 다음 렌더에서 한 번만 onFollow로 넘긴다', () => {
  const started: number[] = [];
  // 게임 훅처럼 apply 안에서 금액을 바꾸고, onFollow는 그 렌더의 금액으로 시작한다.
  function Table() {
    const [stake, setStake] = useState(100);
    return <GameVoice<string, string> {...base} ready capture={() => 'ticket'}
      apply={(_, ticket) => { setStake(500); return { message: '시작을 요청했어요.', applied: true, follow: ticket }; }}
      onFollow={(ticket) => { expect(ticket).toBe('ticket'); started.push(stake); }} />;
  }
  render(<Table />);
  type('오백 걸고 시작');
  expect(started).toEqual([500]);
  type('오백 걸고 시작');
  expect(started).toEqual([500, 500]);
});

it('follow가 없으면 onFollow를 부르지 않는다', () => {
  const onFollow = vi.fn();
  render(<GameVoice<number, number> {...base} ready capture={() => 1} apply={() => ({ message: '금액을 바꿨어요.', applied: true, follow: null })} onFollow={onFollow} />);
  type('천');
  expect(onFollow).not.toHaveBeenCalled();
});

it('음성 인식이 없는 브라우저에는 안내를 보이고 누르고 말하기를 막는다', () => {
  render(<GameVoice {...base} ready capture={() => 1} apply={() => ({ message: '', applied: true })} />);
  expect(screen.getByText(/이 브라우저는 음성 인식을 지원하지 않아요/)).toBeTruthy();
  expect((screen.getByRole('button', { name: '누르는 동안 말하기' }) as HTMLButtonElement).disabled).toBe(true);
});

it('아이폰 Chrome은 인식 API가 있어도 막고 Safari로 안내한다', () => {
  const browser = window as unknown as { webkitSpeechRecognition?: unknown };
  browser.webkitSpeechRecognition = class {};
  const agent = vi.spyOn(navigator, 'userAgent', 'get').mockReturnValue(
    'Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/131.0.6778.73 Mobile/15E148 Safari/604.1');
  try {
    render(<GameVoice {...base} ready capture={() => 1} apply={() => ({ message: '', applied: true })} />);
    expect(screen.getByText(/아이폰에서는 Safari에서만 음성 인식이 돼요/)).toBeTruthy();
    expect((screen.getByRole('button', { name: '누르는 동안 말하기' }) as HTMLButtonElement).disabled).toBe(true);
    expect(screen.queryByRole('button', { name: /상시 듣기/ })).toBeNull();
  } finally {
    agent.mockRestore();
    delete browser.webkitSpeechRecognition;
  }
});

it('아이폰 Safari는 인식 API를 그대로 쓴다', () => {
  const browser = window as unknown as { webkitSpeechRecognition?: unknown };
  browser.webkitSpeechRecognition = class {};
  const agent = vi.spyOn(navigator, 'userAgent', 'get').mockReturnValue(
    'Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1');
  try {
    render(<GameVoice {...base} ready capture={() => 1} apply={() => ({ message: '', applied: true })} />);
    expect(screen.queryByText(/지원하지 않아요|Safari에서만/)).toBeNull();
    expect((screen.getByRole('button', { name: '누르는 동안 말하기' }) as HTMLButtonElement).disabled).toBe(false);
  } finally {
    agent.mockRestore();
    delete browser.webkitSpeechRecognition;
  }
});

it('상시 듣기는 말하기 시작한 때의 표식으로 적용해, 말하는 사이 바뀐 상황을 게임이 알 수 있다', () => {
  // 2026-11-11 점검 ⑧: 예전에는 문장이 끝난 순간의 표식을 넘겨 "말하는 동안 바뀌었는지" 비교가 늘 통과했다.
  type Result = { isFinal: boolean; length: number; 0: { transcript: string } };
  let current: { interimResults: boolean; onresult: ((e: { resultIndex: number; results: Result[] }) => void) | null } | null = null;
  const browser = window as unknown as { SpeechRecognition?: unknown };
  browser.SpeechRecognition = class {
    lang = ''; continuous = false; interimResults = false;
    onstart = null; onresult = null; onerror = null; onend = null;
    constructor() { current = this as never; }
    start() {} stop() {} abort() {}
  };
  const result = (transcript: string, isFinal: boolean): Result => ({ isFinal, length: 1, 0: { transcript } });
  try {
    let version = 1;
    const apply = vi.fn((): VoiceResult => ({ message: '콜을 보냈어요.', applied: true }));
    render(<GameVoice {...base} ready capture={() => version} apply={apply} />);
    fireEvent.click(screen.getByRole('button', { name: /상시 듣기/ }));
    expect(current!.interimResults).toBe(true);

    current!.onresult!({ resultIndex: 0, results: [result('콜', false)] });
    version = 2; // 말하는 사이 상대가 레이즈
    current!.onresult!({ resultIndex: 0, results: [result('콜', true)] });
    expect(apply).toHaveBeenLastCalledWith('콜', 1);

    // 다음 문장은 그 문장을 말하기 시작한 때의 표식을 쓴다. 중간 결과 없이 끝나면 끝난 때의 표식이다.
    current!.onresult!({ resultIndex: 1, results: [result('콜', true), result('다이', true)] });
    expect(apply).toHaveBeenLastCalledWith('다이', 2);
  } finally {
    delete browser.SpeechRecognition;
  }
});

it('인식을 지원하면 누르고 말하기를 열고 안내 문구에 인식 서비스 안내를 붙인다', () => {
  const browser = window as unknown as { SpeechRecognition?: unknown };
  browser.SpeechRecognition = class {};
  try {
    render(<GameVoice {...base} ready capture={() => 1} apply={() => ({ message: '', applied: true })} />);
    expect(screen.queryByText(/지원하지 않아요/)).toBeNull();
    expect((screen.getByRole('button', { name: '누르는 동안 말하기' }) as HTMLButtonElement).disabled).toBe(false);
    expect(screen.getByText(/예: “시작” · 다른 화면은 “로비 가자”.* · 음성은 브라우저의 인식 서비스/)).toBeTruthy();
  } finally {
    delete browser.SpeechRecognition;
  }
});

it('음성 칸이 화면 밖이면 작은 말하기 버튼을 띄우고, 칸이 보이면 숨긴다', async () => {
  let report: (seen: boolean) => void = () => {};
  vi.stubGlobal('IntersectionObserver', class {
    constructor(callback: (entries: { isIntersecting: boolean }[]) => void) { report = (seen) => callback([{ isIntersecting: seen }]); }
    observe() {} disconnect() {}
  });
  const { container } = render(<GameVoice {...base} ready capture={() => 1} apply={() => ({ message: '', applied: true })} />);
  // 테스트 브라우저에는 음성 인식이 없어 가짜 응답으로 바꾼다(실제 인식 미지원이면 떠 있는 버튼도 숨긴다).
  fireEvent.change(screen.getByLabelText('음성 입력 방식'), { target: { value: 'mock' } });
  const fab = () => container.querySelector<HTMLDivElement>('.voice-fab')!;
  expect(fab().hidden).toBe(true);
  const { act } = await import('@testing-library/react');
  act(() => report(false));
  expect(fab().hidden).toBe(false);
  expect(screen.getByRole('button', { name: '누르는 동안 말하기 (VOICE PLAY)' })).toBeTruthy();
  act(() => report(true));
  expect(fab().hidden).toBe(true);
  vi.unstubAllGlobals();
});

it('게임 명령이 아니면 화면 이동 명령으로 보고 옮겨 간다', async () => {
  window.location.hash = '#/blackjack';
  render(<GameVoice {...base} ready capture={() => 1} apply={() => ({ message: '알아듣지 못했어요.', applied: false })} />);
  type('로비 가자');
  expect(await screen.findByText('로비로 갈게요.')).toBeTruthy();
  expect(window.location.hash).toBe('#/');
});

it('게임 명령으로 처리되면 화면을 옮기지 않는다', () => {
  window.location.hash = '#/baccarat';
  render(<GameVoice {...base} ready capture={() => 1} apply={() => ({ message: '베팅했어요.', applied: true })} />);
  type('바카라 가자');
  expect(screen.getByText('베팅했어요.')).toBeTruthy();
  expect(window.location.hash).toBe('#/baccarat');
});

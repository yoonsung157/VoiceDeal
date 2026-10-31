import type { VoiceState } from './session';

export const PHRASES = [
  '플레이어에 100칩', '뱅커에 500칩', '타이에 천 칩', '게임 시작', '베팅 취소',
  // 바카라 음성 베팅 해석기(voiceCommand.ts)의 숫자 표기·한 번에 시작·부정 거부 확인용
  '뱅커 오백', '플레이어 천오백 칩 걸고 시작', '플레이어 말고 뱅커',
];
export type TrialMode = 'mock' | 'browser';
export type Trial = {
  mode: TrialMode;
  expected: string;
  transcript?: string;
  error?: string;
  latencyMs?: number;
  match: boolean;
};

// Spacing and punctuation vary between engines; numerals are left for the command parser to judge.
export const compact = (text: string) => text.replace(/[\s.,!?·~]/g, '');

export function toTrial(state: VoiceState, mode: TrialMode, expected: string): Trial | undefined {
  if (state.phase === 'success' && state.result) {
    const { transcript } = state.result;
    return { mode, expected, transcript, latencyMs: state.latencyMs, match: mode === 'browser' && compact(transcript) === compact(expected) };
  }
  if (state.phase === 'error') return { mode, expected, error: state.message, match: false };
  return undefined;
}

export function summarize(trials: Trial[]) {
  const real = trials.filter((trial) => trial.mode === 'browser');
  const latencies = real.flatMap((trial) => trial.latencyMs ?? []).sort((a, b) => a - b);
  return {
    total: real.length,
    matched: real.filter((trial) => trial.match).length,
    failed: real.filter((trial) => trial.error).length,
    medianMs: latencies.length ? latencies[Math.floor((latencies.length - 1) / 2)] : undefined,
  };
}

const cell = (text: string) => text.replace(/\|/g, '\\|');
export function toMarkdown(trials: Trial[], environment: string): string {
  const { total, matched, failed, medianMs } = summarize(trials);
  return [
    `환경: ${environment}`,
    `실제 인식 ${total}회 · 일치 ${matched}회 · 실패 ${failed}회 · 지연 중앙값 ${medianMs ?? '-'}ms`,
    '',
    '| # | 방식 | 기대 문장 | 결과 | 일치 | 지연(ms) |',
    '| --- | --- | --- | --- | --- | --- |',
    ...trials.map((trial, index) => `| ${index + 1} | ${trial.mode === 'browser' ? '실제' : '가짜'} | ${cell(trial.expected)} | ${cell(trial.transcript ?? `실패: ${trial.error ?? ''}`)} | ${trial.mode === 'browser' ? (trial.match ? 'O' : 'X') : '-'} | ${trial.latencyMs ?? '-'} |`),
  ].join('\n');
}

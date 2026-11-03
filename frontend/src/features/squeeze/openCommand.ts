/** 조이는 중의 음성 명령. "바로 열어"는 남은 단계를 건너뛰고, "열어"·"올려"·"다음"은 한 단계 넘긴다. 아니면 null(베팅 명령으로 읽는다). */
export type OpenCommand = 'openNow' | 'advance';

const OPEN_NOW = /바로|한번에|한꺼번에|다열|전부|모두/;
const ADVANCE = /열어|오픈|올려|넘겨|다음|조여|까|뒤집/;

export function parseOpenCommand(transcript: string): OpenCommand | null {
  const text = transcript.replace(/[\s.,!?·~]/g, '');
  if (!ADVANCE.test(text) && !/바로/.test(text)) return null;
  return OPEN_NOW.test(text) ? 'openNow' : 'advance';
}

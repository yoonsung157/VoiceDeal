/**
 * 오류 신고에 함께 보낼 최근 화면 오류 기록. 브라우저 안에서만 최근 20줄을 들고 있고, 회원이 "오류 신고"를 보낼 때만 서버로 간다.
 * 스크립트 오류·처리되지 않은 Promise 거절·API 실패(4xx 코드, 5xx·네트워크 오류)를 시각과 화면 경로와 함께 한 줄로 남긴다.
 */
const LIMIT = 20;
const LINE_MAX = 300;
const lines: string[] = [];

export function recordClientError(text: string): void {
  const route = typeof location !== 'undefined' ? location.hash || '#/' : '';
  const line = `${new Date().toISOString()} ${route} ${text}`.slice(0, LINE_MAX);
  lines.push(line);
  if (lines.length > LIMIT) lines.splice(0, lines.length - LIMIT);
}

/** 오래된 것부터 최근까지. */
export const recentClientErrors = (): string[] => [...lines];

/** 테스트에서 기록을 비운다. */
export const clearClientErrors = () => { lines.length = 0; };

let installed = false;
/** 앱을 시작할 때 한 번 부른다. */
export function installErrorLog(): void {
  if (installed || typeof window === 'undefined') return;
  installed = true;
  window.addEventListener('error', (event) => {
    recordClientError(`오류: ${event.message}${event.filename ? ` (${event.filename.split('/').pop()}:${event.lineno})` : ''}`);
  });
  window.addEventListener('unhandledrejection', (event) => {
    const reason = event.reason instanceof Error ? `${event.reason.name}: ${event.reason.message}` : String(event.reason);
    recordClientError(`처리 안 된 거절: ${reason}`);
  });
}

/** 지금 화면 파일 이름(배포마다 바뀜). 어떤 배포에서 난 오류인지 알 수 있다. */
export function appVersion(): string {
  if (typeof document === 'undefined') return '';
  const script = document.querySelector<HTMLScriptElement>('script[type="module"][src*="/assets/"]');
  return script ? script.src.split('/').pop() ?? '' : 'dev';
}

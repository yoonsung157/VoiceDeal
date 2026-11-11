// 세븐 포커 "바뀜" 알림. 알림에는 카드·칩이 없고, 받으면 HTTP로 최신 상태를 다시 조회한다.
// 연결이 끊기면 다시 붙고, 다시 붙은 직후에도 조회해 놓친 알림과 무관하게 화면을 맞춘다.
// 끊길 때마다 서버 확인(serverBack)에도 알려, 요청을 보내지 않고 보기만 하는 동안 서버가 멈춰도 상단 서버 표시가 바뀌게 한다.
import { noteServerTrouble } from '../../shared/api/serverBack';

export interface SocketLike {
  onopen: (() => void) | null;
  onmessage: ((event: { data: unknown }) => void) | null;
  onclose: (() => void) | null;
  close(): void;
}
export type SocketFactory = (url: string) => SocketLike;
export type LinkStatus = 'connecting' | 'live' | 'down';

/** 다시 연결하기까지 기다리는 시간. 마지막 값을 계속 쓴다. */
export const RECONNECT_DELAYS_MS = [1000, 2000, 5000, 10000];

export function socketUrl(roomId: number | null, location: { protocol: string; host: string }): string {
  const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
  return `${scheme}://${location.host}/api/seven-poker/ws${roomId === null ? '' : `?roomId=${roomId}`}`;
}

/** 알림이 roomId(로비는 null)와 관련 있는지. 모르는 형식은 무시한다. */
export function isRelevant(data: unknown, roomId: number | null): boolean {
  if (typeof data !== 'string') return false;
  try {
    const message: unknown = JSON.parse(data);
    if (typeof message !== 'object' || message === null) return false;
    const { type, roomId: changed } = message as { type?: unknown; roomId?: unknown };
    return roomId === null ? type === 'rooms-changed' : type === 'room-changed' && changed === roomId;
  } catch {
    return false;
  }
}

interface Options {
  roomId: number | null;
  url: string;
  /** 알림이 이 화면과 관련 있는지. 없으면 roomId로 판단한다(공유 테이블은 자기 판단을 넘긴다). */
  relevant?: (data: unknown) => boolean;
  onChange: () => void;
  onStatus?: (status: LinkStatus) => void;
  create?: SocketFactory;
  schedule?: (run: () => void, ms: number) => () => void;
  /** 연결이 저절로 끊겼을 때 부른다. 기본은 서버 확인 시작(이미 확인 중이면 아무것도 안 함). */
  onTrouble?: () => void;
}

// 브라우저 WebSocket은 이벤트 인자를 받는 핸들러 타입이라 인자를 쓰지 않는 SocketLike로 좁혀 쓴다.
const browserSocket: SocketFactory = (url) => new WebSocket(url) as unknown as SocketLike;
const defaultSchedule = (run: () => void, ms: number) => { const id = setTimeout(run, ms); return () => clearTimeout(id); };

/** 알림 연결을 열고 닫는 함수를 돌려준다. 연결될 때마다(처음 포함) onChange를 불러 상태를 다시 맞춘다. */
export function watchChanges({ roomId, url, relevant, onChange, onStatus, create = browserSocket, schedule = defaultSchedule, onTrouble = noteServerTrouble }: Options): () => void {
  let stopped = false;
  let attempt = 0;
  let socket: SocketLike | null = null;
  let cancelTimer: (() => void) | null = null;

  const open = () => {
    if (stopped) return;
    onStatus?.('connecting');
    socket = create(url);
    socket.onopen = () => { attempt = 0; onStatus?.('live'); onChange(); };
    socket.onmessage = (event) => { if (relevant ? relevant(event.data) : isRelevant(event.data, roomId)) onChange(); };
    socket.onclose = () => {
      socket = null;
      if (stopped) return;
      onStatus?.('down');
      onTrouble();
      const delay = RECONNECT_DELAYS_MS[Math.min(attempt, RECONNECT_DELAYS_MS.length - 1)];
      attempt++;
      cancelTimer = schedule(open, delay);
    };
  };
  open();

  return () => {
    stopped = true;
    cancelTimer?.();
    if (socket) { socket.onclose = null; socket.onmessage = null; socket.close(); }
  };
}

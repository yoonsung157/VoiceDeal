import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError } from '../../shared/api/client';
import { sendSame } from '../../shared/api/retry';
import type { SendDeps } from '../../shared/api/retry';
import { useSession } from '../auth/session';
import { act, choose, createRoom, getRoom, getRooms, roomCommand } from './api';
import type { Action, RoomCommand, RoomList, RoomView } from './api';
import { isNewer } from './flow';
import { socketUrl, watchChanges } from './socket';
import type { LinkStatus } from './socket';

export type RoomPhase = 'loading' | 'ready' | 'sending' | 'retrying' | 'uncertain' | 'offline' | 'gone';
const deps: SendDeps = { wait: (ms) => new Promise((resolve) => setTimeout(resolve, ms)), timeoutMs: 8000, retryDelaysMs: [500, 1500, 3000] };
const errorText = (error: unknown) => error instanceof ApiError ? error.message : '서버와 연결이 불안정해요.';

export const roomHref = (roomId: number) => `#/seven-poker/${roomId}`;
export const LOBBY_HREF = '#/seven-poker';

/**
 * 알림이 올 때마다 load를 부른다. 조회가 진행 중이면 끝난 뒤 한 번만 더 부른다(알림이 몰려도 요청은 최대 2개).
 * 연결 상태도 함께 돌려준다.
 */
export function useWatchedLoad(roomId: number | null, load: () => Promise<void>): LinkStatus {
  const [link, setLink] = useState<LinkStatus>('connecting');
  const latest = useRef(load);
  latest.current = load;
  useEffect(() => {
    let running = false;
    let again = false;
    let active = true;
    const run = async () => {
      if (running) { again = true; return; }
      running = true;
      try {
        do { again = false; await latest.current().catch(() => {}); } while (again && active);
      } finally { running = false; }
    };
    const stop = watchChanges({
      roomId, url: socketUrl(roomId, window.location), onChange: () => { void run(); },
      onStatus: (status) => { if (active) setLink(status); },
    });
    return () => { active = false; stop(); };
  }, [roomId]);
  return link;
}

/**
 * 결과를 모르는 채 끝난 요청(연결 끊김·시간 초과)을 기억했다가, 같은 일(같은 이름의 방 만들기·같은 방 들어가기)을 다시 누르면
 * 같은 요청 ID로 보낸다. 예전에는 새 ID를 만들어, 실제로는 성공했던 방 만들기가 한 번 더 될 수 있었다(2026-11-11 점검 ⑫).
 * 서버가 거절했거나 성공하면 잊는다. 세 포커 로비가 함께 쓴다.
 */
export function useSameRequestId() {
  const pending = useRef<{ key: string; id: string } | null>(null);
  return {
    idFor: (key: string) => pending.current?.key === key ? pending.current.id : crypto.randomUUID(),
    settle: (key: string, id: string, error?: unknown) => {
      pending.current = error !== undefined && !(error instanceof ApiError) ? { key, id } : null;
    },
  };
}

/** 로비의 방 목록. 방이 생기거나 인원이 바뀌면 알림을 받아 다시 읽는다. */
export function useSevenPokerLobby() {
  const { signedOut } = useSession();
  const [list, setList] = useState<RoomList | null>(null);
  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    try {
      setList(await getRooms());
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) { signedOut(); return; }
      setMessage(errorText(error));
    }
  }, [signedOut]);
  const link = useWatchedLoad(null, load);
  const same = useSameRequestId();

  /** 요청 하나를 보내고 성공하면 그 방으로 간다. 같은 요청 ID로만 다시 보낸다. */
  const enter = async (key: string, id: string, run: (signal: AbortSignal) => Promise<RoomView>) => {
    if (busy) return;
    setBusy(true); setMessage('');
    try {
      const room = await sendSame(deps, run);
      same.settle(key, id);
      window.location.hash = roomHref(room.roomId);
    } catch (error) {
      same.settle(key, id, error);
      if (error instanceof ApiError && error.status === 401) { signedOut(); return; }
      setMessage(errorText(error));
      void load();
    } finally { setBusy(false); }
  };

  const create = (name: string) => {
    const key = `create:${name.trim()}`;
    const request = { requestId: same.idFor(key), name: name.trim() };
    void enter(key, request.requestId, (signal) => createRoom(request, signal));
  };
  const join = (roomId: number) => {
    const key = `join:${roomId}`;
    const requestId = same.idFor(key);
    void enter(key, requestId, (signal) => roomCommand(roomId, 'join', requestId, signal));
  };

  return { list, message, busy, link, create, join };
}

/**
 * 한 방의 화면 상태. 서버(GET 방 상태)가 기준이라 새로고침·재연결 때 그대로 이어진다.
 * 내 요청은 한 번에 하나만 보내고, 응답이 불확실하면 같은 요청 ID로 다시 보낸다.
 */
export function useSevenPokerRoom(roomId: number) {
  const { me, signedOut } = useSession();
  const [room, setRoom] = useState<RoomView | null>(null);
  const [phase, setPhase] = useState<RoomPhase>('loading');
  const [message, setMessage] = useState('');
  const pending = useRef<((signal: AbortSignal) => Promise<RoomView>) | null>(null);
  const current = useRef(room);
  current.current = room;
  // 늦게 도착한 조회 결과가 더 새 결과를 덮어쓰지 않게, 마지막으로 보낸 조회만 반영한다.
  const loadSeq = useRef(0);

  const apply = useCallback((view: RoomView) => {
    if (!isNewer(current.current, view)) return;
    current.current = view;
    setRoom(view);
  }, []);

  const load = useCallback(async () => {
    const seq = ++loadSeq.current;
    try {
      const view = await getRoom(roomId);
      if (seq !== loadSeq.current) return;
      apply(view);
      setPhase((p) => p === 'loading' || p === 'offline' ? 'ready' : p);
    } catch (error) {
      if (seq !== loadSeq.current) return;
      if (error instanceof ApiError && error.status === 401) { signedOut(); return; }
      if (error instanceof ApiError && error.code === 'ROOM_NOT_FOUND') { setPhase('gone'); return; }
      setPhase((p) => p === 'loading' ? 'offline' : p);
      setMessage(errorText(error));
    }
  }, [roomId, apply, signedOut]);

  useEffect(() => {
    current.current = null;
    setRoom(null); setPhase('loading'); setMessage(''); pending.current = null;
  }, [roomId, me.id]);
  const link = useWatchedLoad(roomId, load);

  const send = async (run: (signal: AbortSignal) => Promise<RoomView>) => {
    pending.current = run;
    setPhase('sending'); setMessage('');
    try {
      const view = await sendSame(deps, run, () => setPhase('retrying'));
      pending.current = null;
      apply(view);
      setPhase('ready');
    } catch (error) {
      if (error instanceof ApiError) {
        pending.current = null;
        if (error.status === 401) { signedOut(); return; }
        setMessage(error.message);
        setPhase(error.code === 'ROOM_NOT_FOUND' ? 'gone' : 'ready');
        // 거절은 대개 화면이 서버보다 늦었다는 뜻이다. 최신 상태로 맞춘다.
        void load();
      } else {
        setPhase('uncertain');
        setMessage('결과를 아직 확인하지 못했어요. 같은 요청으로 다시 확인하면 두 번 처리되지 않아요.');
      }
    }
  };

  const busy = phase !== 'ready';
  const command = (name: RoomCommand) => {
    if (busy) return;
    const requestId = crypto.randomUUID();
    void send((signal) => roomCommand(roomId, name, requestId, signal));
  };
  const pick = (discard: number, open: number) => {
    const hand = current.current?.hand;
    if (busy || !hand || hand.phase !== 'CHOICE') return;
    const request = { requestId: crypto.randomUUID(), discard, open };
    void send((signal) => choose(hand.roundId, request, signal));
  };
  const play = (action: Action) => {
    const hand = current.current?.hand;
    if (busy || !hand || hand.myActions[action] === undefined) return;
    const request = { requestId: crypto.randomUUID(), action, expectedVersion: hand.version };
    void send((signal) => act(hand.roundId, request, signal));
  };
  const retry = () => { if (pending.current && phase === 'uncertain') void send(pending.current); };

  return {
    me, room, phase, message, link, busy,
    join: () => command('join'), leave: () => command('leave'), start: () => command('start'),
    pick, play, retry, reload: () => { void load(); },
  };
}

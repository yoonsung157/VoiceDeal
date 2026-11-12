import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, holdChips, onToppedUp } from '../../shared/api/client';
import { useSession } from '../auth/session';
import { watchChanges } from '../sevenPoker/socket';
import type { LinkStatus } from '../sevenPoker/socket';
import { cancelBets, getTable, isTableChange, liveSocketUrl, placeBets } from './api';
import type { LiveGame, TableView } from './api';
import { playSound } from '../../shared/sound/engine';

/** 화면 시계를 다시 그리는 간격. 남은 초와 카드 공개 진행이 이 간격으로 바뀐다. */
const TICK_MS = 200;
/** 단계가 끝났는데 알림이 오지 않으면 이만큼 뒤에 직접 다시 읽는다(서버는 1초마다 판을 넘긴다). */
const LATE_REFRESH_MS = 1500;
const errorText = (error: unknown) => error instanceof ApiError ? error.message : '서버와 연결이 불안정해요.';

/**
 * 공유 테이블 하나를 따라간다. WebSocket "바뀜" 알림마다 상태를 다시 읽고, 서버 시각과 내 시계의 차이(offset)로
 * 남은 시간과 카드 공개 진행을 계산한다. 연결 수가 서버의 "보는 사람 수"이므로 이 훅이 살아 있는 동안 테이블이 돈다.
 */
export function useLiveTable<R>(game: LiveGame, isResult: (r: unknown) => r is R) {
  const { signedOut } = useSession();
  const [view, setView] = useState<TableView<R> | null>(null);
  const [offline, setOffline] = useState(false);
  const [link, setLink] = useState<LinkStatus>('connecting');
  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);
  const [now, setNow] = useState(() => Date.now());
  const offset = useRef(0);
  const lastRefresh = useRef(0);
  const shownRound = useRef<number | null | undefined>(undefined);
  const generation = useRef(0);
  // 다시 읽기 순번. 알림·시계·베팅 뒤 읽기가 겹치면 늦게 도착한 옛 응답이 새 상태를 덮지 않게 이미 반영한 것보다 먼저 보낸 요청의 응답은 버린다(2026-11-11 점검 ⑨).
  const seq = useRef(0);
  const applied = useRef(0);
  // 보내는 중이면 음성·스페이스 키로 같은 동작을 또 보내지 않는다(새 요청 ID로 두 번 나가던 것, 2026-11-11 점검 ⑫).
  const sending = useRef(false);
  const check = useRef(isResult);
  check.current = isResult;

  const refresh = useCallback(async () => {
    const gen = generation.current;
    const mine = ++seq.current;
    lastRefresh.current = Date.now();
    try {
      const next = await getTable(game, (r: unknown): r is R => check.current(r));
      if (gen !== generation.current || mine < applied.current) return;
      applied.current = mine;
      offset.current = Date.parse(next.serverNow) - Date.now();
      // 새 판이 열리면 지난 판의 안내("~칩을 걸었어요" 등)를 지운다.
      if (shownRound.current !== undefined && shownRound.current !== next.roundId) setMessage('');
      shownRound.current = next.roundId;
      setView(next);
      setOffline(false);
    } catch (error) {
      if (gen !== generation.current || mine < applied.current) return;
      if (error instanceof ApiError && error.status === 401) { signedOut(); return; }
      setOffline(true);
      setMessage(errorText(error));
    }
  }, [game, signedOut]);

  useEffect(() => {
    const stop = watchChanges({
      roomId: null, url: liveSocketUrl(game, window.location), relevant: (data) => isTableChange(data, game),
      onChange: () => { void refresh(); }, onStatus: setLink,
    });
    return () => { generation.current++; stop(); };
  }, [game, refresh]);

  // 상단 잔액의 충전 버튼으로 충전하면 이 화면의 잔액도 다시 읽는다.
  useEffect(() => onToppedUp(() => { void refresh(); }), [refresh]);

  // 시계. 단계 끝 시각이 지났는데 알림이 늦으면 직접 다시 읽는다(연결이 끊긴 동안도 이렇게 따라간다).
  const latest = useRef(view);
  latest.current = view;
  useEffect(() => {
    const id = window.setInterval(() => {
      const current = Date.now();
      setNow(current);
      const ends = latest.current?.phaseEndsAt;
      const serverNow = current + offset.current;
      const late = ends ? serverNow - Date.parse(ends) > LATE_REFRESH_MS : latest.current?.phase === 'CLOSING';
      if ((late || !latest.current) && current - lastRefresh.current > LATE_REFRESH_MS) void refresh();
    }, TICK_MS);
    return () => window.clearInterval(id);
  }, [refresh]);

  /** 같은 요청을 한 번 더 보내도 서버는 한 번만 처리한다(requestId). 연결 문제면 한 번 다시 보낸다. */
  const send = async <T,>(run: () => Promise<T>, done: (value: T) => string) => {
    sending.current = true;
    setBusy(true); setMessage('');
    try {
      let value: T;
      try { value = await run(); } catch (error) {
        if (error instanceof ApiError) throw error;
        value = await run();
      }
      setMessage(done(value));
      return true;
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) { signedOut(); return false; }
      setMessage(errorText(error));
      return false;
    } finally {
      sending.current = false;
      setBusy(false);
      void refresh();
    }
  };

  const place = (bets: { spot: string; stake: number }[], done: string) => {
    if (sending.current) return false;
    const roundId = latest.current?.roundId;
    if (roundId == null) return Promise.resolve(false);
    const requestId = crypto.randomUUID();
    return send(() => placeBets(game, { requestId, roundId, bets }), () => done).then((ok) => { if (ok) playSound('betPlaced'); return ok; });
  };

  const cancel = () => {
    if (sending.current) return false;
    const roundId = latest.current?.roundId;
    if (roundId == null) return Promise.resolve(false);
    const requestId = crypto.randomUUID();
    return send(() => cancelBets(game, { requestId, roundId }), () => '베팅을 취소하고 칩을 돌려받았어요.').then((ok) => { if (ok) playSound('chipStack'); return ok; });
  };

  return { view, offline, link, message, setMessage, busy, serverNow: now + offset.current, refresh, place, cancel };
}

/** 카드 공개가 끝날 때까지 상단 잔액이 결과를 미리 보여 주지 않게 막는다(내가 건 판일 때). */
export function useChipHold(holding: boolean) {
  useEffect(() => {
    if (!holding) return;
    return holdChips();
  }, [holding]);
}

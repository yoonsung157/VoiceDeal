import { useEffect, useRef, useState } from 'react';
import { onServerBack } from '../../shared/api/serverBack';
import { ApiError, CHIPS_CHANGED, announceToppedUp, chargedText, chipsHeld, getBalance, topUp } from '../../shared/api/client';
import { formatChips } from '../../shared/cards';
import { playSound } from '../../shared/sound/engine';
import { BIG_WIN } from '../../shared/sound/recipes';

type Wallet = { kind: 'loading' } | { kind: 'ready'; balance: number } | { kind: 'error' };

const REFRESH_DELAY_MS = 300;
const NOTICE_MS = 4000;
/** 서버의 무료 충전 조건(잔액 100칩 미만)과 같다. 진행 중인 게임·하루 4번은 서버가 확인한다. */
export const TOP_UP_BELOW = 100;

/**
 * 상단에 고정하는 로그인한 사용자의 잔액과 무료 충전 버튼. 게임 요청·화면 이동·창으로 돌아올 때 서버에서 다시 읽는다.
 * 연달아 온 신호는 잠깐 모아 한 번만 읽고, 게임 연출 중(`holdChips`)에는 풀릴 때까지 읽지 않는다.
 * 충전하면 게임 화면이 자기 잔액을 맞추도록 `announceToppedUp`으로 알린다.
 */
export function WalletBadge({ userId }: { userId: number }) {
  const [wallet, setWallet] = useState<Wallet>({ kind: 'loading' });
  const [charging, setCharging] = useState(false);
  const [notice, setNotice] = useState<{ text: string; ok: boolean }>();
  const noticeTimer = useRef<ReturnType<typeof setTimeout>>(undefined);
  // 마지막으로 보여 준 잔액. 다시 읽은 잔액이 더 크면 칩을 받은 것이다(게임 결과는 연출이 끝나 holdChips가 풀린 뒤에 읽히므로 결과를 미리 알리지 않는다).
  const shown = useRef<number | null>(null);
  const showBalance = (balance: number, charged = false) => {
    const before = shown.current;
    shown.current = balance;
    if (charged) playSound('topUp');
    else if (before !== null && balance > before) playSound(balance - before >= BIG_WIN ? 'bigWin' : 'payout');
    setWallet({ kind: 'ready', balance });
  };
  const showRef = useRef(showBalance);
  showRef.current = showBalance;
  useEffect(() => {
    let controller = new AbortController();
    let timer: ReturnType<typeof setTimeout> | undefined;
    const load = () => {
      controller.abort();
      controller = new AbortController();
      const { signal } = controller;
      getBalance(signal)
        // 읽는 사이 연출이 시작됐으면 결과를 미리 보여 주지 않는다. 연출이 끝나면(holdChips 해제) 다시 읽는다.
        .then(({ balance }) => { if (!chipsHeld()) showRef.current(balance); })
        .catch(() => { if (!signal.aborted) setWallet((current) => current.kind === 'ready' ? current : { kind: 'error' }); });
    };
    // 신호를 받은 때와 실제로 읽는 때(0.3초 뒤) 모두 확인한다. 공유 테이블은 결과가 담긴 응답 직후 화면이 잔액을 붙잡으므로,
    // 받은 때만 보면 그 사이 예약된 읽기가 공개 전에 잔액을 올려 버린다.
    const schedule = () => { clearTimeout(timer); if (!chipsHeld()) timer = setTimeout(() => { if (!chipsHeld()) load(); }, REFRESH_DELAY_MS); };
    load();
    window.addEventListener(CHIPS_CHANGED, schedule);
    window.addEventListener('hashchange', schedule);
    window.addEventListener('focus', schedule);
    // 배포·재시작으로 못 읽었으면 서버가 돌아올 때 다시 읽는다(화면을 옮기거나 창을 다시 누르지 않아도).
    const stopServerBack = onServerBack(schedule);
    return () => {
      clearTimeout(timer); controller.abort(); stopServerBack();
      window.removeEventListener(CHIPS_CHANGED, schedule);
      window.removeEventListener('hashchange', schedule);
      window.removeEventListener('focus', schedule);
    };
  }, [userId]);
  useEffect(() => () => clearTimeout(noticeTimer.current), []);

  const show = (text: string, ok: boolean) => {
    clearTimeout(noticeTimer.current);
    setNotice({ text, ok });
    noticeTimer.current = setTimeout(() => setNotice(undefined), NOTICE_MS);
  };
  const charge = async () => {
    if (charging) return;
    setCharging(true);
    try {
      const result = await topUp(crypto.randomUUID());
      showBalance(result.balanceAfter, true);
      announceToppedUp(result.balanceAfter);
      show(chargedText(result), true);
    } catch (error) {
      show(error instanceof ApiError ? error.message : '충전 결과를 확인하지 못했어요. 잠시 뒤 잔액을 확인해 주세요.', false);
    } finally { setCharging(false); }
  };
  const canCharge = wallet.kind === 'ready' && wallet.balance < TOP_UP_BELOW && !charging;

  return <div className="wallet wallet-badge" aria-label="보유 칩">
    <span className="coin" aria-hidden="true">₩</span>
    <span aria-live="polite">
      {wallet.kind === 'ready' && <p className="amount">{formatChips(wallet.balance)} 칩</p>}
      {wallet.kind === 'loading' && <p className="muted">확인 중</p>}
      {wallet.kind === 'error' && <p className="muted">잔액 오류</p>}
    </span>
    <button type="button" className="charge" disabled={!canCharge} onClick={() => void charge()} aria-label="무료 충전"
      title={wallet.kind === 'ready' && wallet.balance >= TOP_UP_BELOW ? '잔액이 100칩 미만일 때 충전할 수 있어요(하루 4번)' : '무료 충전 10,000칩(하루 4번)'}>
      {charging ? '…' : <><span aria-hidden="true">+</span><span className="charge-word" aria-hidden="true">충전</span></>}</button>
    {notice && <p className={notice.ok ? 'wallet-notice' : 'wallet-notice warn'} role={notice.ok ? 'status' : 'alert'}>{notice.text}</p>}
  </div>;
}

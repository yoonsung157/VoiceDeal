import { useEffect, useRef, useState } from 'react';
import { ApiError, CHIPS_CHANGED, announceToppedUp, chargedText, chipsHeld, getBalance, topUp } from '../../shared/api/client';
import { formatChips } from '../../shared/cards';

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
  useEffect(() => {
    let controller = new AbortController();
    let timer: ReturnType<typeof setTimeout> | undefined;
    const load = () => {
      controller.abort();
      controller = new AbortController();
      const { signal } = controller;
      getBalance(signal)
        .then(({ balance }) => setWallet({ kind: 'ready', balance }))
        .catch(() => { if (!signal.aborted) setWallet((current) => current.kind === 'ready' ? current : { kind: 'error' }); });
    };
    const schedule = () => { clearTimeout(timer); if (!chipsHeld()) timer = setTimeout(load, REFRESH_DELAY_MS); };
    load();
    window.addEventListener(CHIPS_CHANGED, schedule);
    window.addEventListener('hashchange', schedule);
    window.addEventListener('focus', schedule);
    return () => {
      clearTimeout(timer); controller.abort();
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
      setWallet({ kind: 'ready', balance: result.balanceAfter });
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

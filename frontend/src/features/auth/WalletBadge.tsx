import { useEffect, useState } from 'react';
import { CHIPS_CHANGED, chipsHeld, getBalance } from '../../shared/api/client';
import { formatChips } from '../../shared/cards';

type Wallet = { kind: 'loading' } | { kind: 'ready'; balance: number } | { kind: 'error' };

const REFRESH_DELAY_MS = 300;

/**
 * 상단에 고정하는 로그인한 사용자의 잔액. 게임 요청·화면 이동·창으로 돌아올 때 서버에서 다시 읽는다.
 * 연달아 온 신호는 잠깐 모아 한 번만 읽고, 게임 연출 중(`holdChips`)에는 풀릴 때까지 읽지 않는다.
 */
export function WalletBadge({ userId }: { userId: number }) {
  const [wallet, setWallet] = useState<Wallet>({ kind: 'loading' });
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

  return <div className="wallet wallet-badge" aria-live="polite" aria-label="보유 칩">
    <span className="coin" aria-hidden="true">₩</span>
    {wallet.kind === 'ready' && <p className="amount">{formatChips(wallet.balance)} 칩</p>}
    {wallet.kind === 'loading' && <p className="muted">확인 중</p>}
    {wallet.kind === 'error' && <p className="muted">잔액 오류</p>}
  </div>;
}

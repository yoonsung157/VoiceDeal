import { useEffect, useState } from 'react';
import type { ReactNode } from 'react';
import { ROUTE_HREF } from '../app/routes';
import { getBalance } from '../shared/api/client';
import { formatChips } from '../shared/cards';

type Wallet = { kind: 'loading' } | { kind: 'none' } | { kind: 'ready'; balance: number } | { kind: 'error' };

/** 로그인한 사용자의 잔액. 게임에서 칩이 바뀌므로 로비에 올 때마다 서버에서 다시 읽는다. */
function useWallet(userId: number | null): Wallet {
  const [wallet, setWallet] = useState<Wallet>({ kind: 'loading' });
  useEffect(() => {
    if (userId === null) { setWallet({ kind: 'none' }); return; }
    const controller = new AbortController();
    setWallet({ kind: 'loading' });
    getBalance(controller.signal)
      .then(({ balance }) => setWallet({ kind: 'ready', balance }))
      .catch(() => { if (!controller.signal.aborted) setWallet({ kind: 'error' }); });
    return () => controller.abort();
  }, [userId]);
  return wallet;
}

const GAMES = [
  { key: 'baccarat', name: '바카라', en: 'BACCARAT', desc: '플레이어·뱅커·타이 중 하나에 걸고 9에 가까운 쪽을 맞혀요.', meta: '8덱 슈 · 플레이어 2.00x · 뱅커 1.95x · 타이 9.00x', href: ROUTE_HREF.baccarat },
  { key: 'blackjack', name: '블랙잭', en: 'BLACKJACK', desc: '딜러보다 21에 가깝게. 히트·스탠드·더블·스플릿·보험을 말하거나 눌러서 진행해요.', meta: '6덱 · 블랙잭 3:2 · 딜러 소프트 17 히트', href: ROUTE_HREF.blackjack },
  { key: 'poker', name: '세븐 포커', en: 'SEVEN POKER', desc: '2~4명이 한 방에서 함께해요. 초이스로 패를 고르고 삥·따당·하프로 승부해요.', meta: '멀티플레이 · 앤티 100 · 팟 수수료 5%', href: ROUTE_HREF['seven-poker'] },
];

const STEPS = [
  { title: '누르고 말하기', text: '버튼을 누른 채로 “뱅커에 오백 칩”처럼 말하고 손을 떼요.' },
  { title: '선택 확인', text: '알아들은 대상과 금액이 베팅 선택에 바로 표시돼요. 칩은 아직 그대로예요.' },
  { title: '확인 후 시작', text: '“걸고 시작”이라고 말해도 확인 버튼을 눌러야 게임이 시작돼요.' },
];

/** userId는 로그인한 사용자(없으면 null), account는 로그인·가입 또는 내 계정 영역이다. */
export function HomePage({ userId, account }: { userId: number | null; account: ReactNode }) {
  const wallet = useWallet(userId);
  return <>
    <section className="hero">
      <p className="eyebrow">VOICE · MOUSE · VIRTUAL CHIPS</p>
      <h1>목소리로 시작하는<br /><span className="accent">나만의 카지노</span></h1>
      <p className="hero-lead">한국어로 말하거나 마우스로 눌러 베팅하세요. 실제 돈이 아닌 가상 칩으로만 즐겨요.</p>
      <div className="hero-actions">
        <a className="button primary" href={ROUTE_HREF.baccarat}>바카라 시작하기</a>
        <div className="wallet" aria-live="polite">
          <span className="coin" aria-hidden="true">₩</span>
          {wallet.kind === 'ready' && <div><p className="label">CHIP BALANCE</p><p className="amount">{formatChips(wallet.balance)} 칩</p></div>}
          {wallet.kind === 'loading' && <p className="muted">잔액 확인 중</p>}
          {wallet.kind === 'none' && <p className="muted">가입하면 10,000칩을 받아요.</p>}
          {wallet.kind === 'error' && <p className="muted">잔액을 불러오지 못했어요.</p>}
        </div>
      </div>
    </section>

    {account}

    <section className="lobby-section" aria-labelledby="games-title">
      <p className="eyebrow">GAMES</p>
      <h2 id="games-title">게임 고르기</h2>
      <div className="game-grid">
        {GAMES.map((game) => {
          const body = <>
            <p className="game-en">{game.en}</p>
            <h3>{game.name}</h3>
            <p>{game.desc}</p>
            <p className="game-meta">{game.meta}</p>
            {game.href && <span className="game-cta">플레이 →</span>}
          </>;
          return game.href
            ? <a key={game.key} className={`game-card game-${game.key}`} href={game.href}>{body}</a>
            : <div key={game.key} className={`game-card game-${game.key} soon`} aria-disabled="true">{body}</div>;
        })}
      </div>
    </section>

    <section className="lobby-section" aria-labelledby="voice-how-title">
      <p className="eyebrow">HOW TO VOICE BET</p>
      <h2 id="voice-how-title">음성으로 베팅하는 방법</h2>
      <ol className="steps">
        {STEPS.map((step, index) => <li key={step.title}><b className="step-no">{index + 1}</b><div><h3>{step.title}</h3><p>{step.text}</p></div></li>)}
      </ol>
      <p className="voice-help">“플레이어 말고 뱅커”처럼 헷갈리는 말은 실행하지 않아요. 음성이 안 되면 버튼으로 계속할 수 있어요.</p>
    </section>

    <p className="lobby-footer"><a href={ROUTE_HREF['voice-lab']}>개발용 음성 인식 시험실 →</a></p>
  </>;
}

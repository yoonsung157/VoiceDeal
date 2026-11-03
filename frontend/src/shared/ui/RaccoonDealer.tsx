import { useContext } from 'react';
import { SessionContext } from '../../features/auth/session';
import { dealerArt, dealerImageClass } from './dealerArt';

/** 바카라·블랙잭 테이블의 딜러. 상점에서 착용한 딜러 그림을 쓰고, 기본은 연보라 장식·나비넥타이 없는 너구리 투명 이미지다. */
export function RaccoonDealer({ dealing }: { dealing: boolean }) {
  const dealer = useContext(SessionContext)?.me.dealer;
  const art = dealerArt(dealer);
  return <div className={`dealer${dealing ? ' dealing' : ''}`}>
    <img className={dealerImageClass(dealer)} src={art.src} alt={art.alt} width="1254" height="1254" />
    <p className="dealer-name">DEALER</p>
  </div>;
}

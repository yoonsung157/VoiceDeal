import dealerImage from '../assets/raccoon-dealer-lavender.png';

/** 바카라·블랙잭 테이블의 딜러. 연보라 장식·나비넥타이 없는 투명 이미지를 사용한다. */
export function RaccoonDealer({ dealing }: { dealing: boolean }) {
  return <div className={`dealer${dealing ? ' dealing' : ''}`}>
    <img className="dealer-image" src={dealerImage} alt="너구리 딜러" width="1254" height="1254" />
    <p className="dealer-name">DEALER</p>
  </div>;
}

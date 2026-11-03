import raccoonImage from '../assets/raccoon-dealer-lavender.png';
import penguinImage from '../assets/penguin-dealer.webp';

/**
 * 딜러 상품마다 쓰는 그림. 색만 바꾼 너구리(민트·핑크·골드)는 같은 그림에 CSS 필터를 씌운다(styles.css 딜러 부분).
 * 펭귄은 사용자가 준 사진(배경 포함)을 정사각형으로 자른 것이라 둥근 액자 모양(className)으로 보인다.
 */
const ART: Record<string, { src: string; alt: string; className?: string }> = {
  DEALER_PENGUIN: { src: penguinImage, alt: '펭귄 딜러', className: 'framed' },
};
export const dealerArt = (dealer?: string) => (dealer && ART[dealer]) || { src: raccoonImage, alt: '너구리 딜러' };
export const dealerImageClass = (dealer?: string) => ['dealer-image', dealerArt(dealer).className].filter(Boolean).join(' ');

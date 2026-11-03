import raccoonImage from '../assets/raccoon-dealer-lavender.webp';
import penguinImage from '../assets/penguin-dealer.webp';
import monkeyImage from '../assets/monkey-dealer.webp';

/**
 * 딜러 상품마다 쓰는 그림. 색만 바꾼 너구리(민트·핑크·골드)는 같은 그림에 CSS 필터를 씌운다(styles.css 딜러 부분).
 * 펭귄은 사용자가 준 사진에서 배경·테이블을 떼어 낸 투명 그림이다. 원숭이는 사용자가 준 원숭이 그림 가운데(조끼·카드)를 검은 배경에서 떼어 냈다.
 */
const ART: Record<string, { src: string; alt: string }> = {
  DEALER_PENGUIN: { src: penguinImage, alt: '펭귄 딜러' },
  DEALER_MONKEY: { src: monkeyImage, alt: '원숭이 딜러' },
};
export const dealerArt = (dealer?: string) => (dealer && ART[dealer]) || { src: raccoonImage, alt: '너구리 딜러' };

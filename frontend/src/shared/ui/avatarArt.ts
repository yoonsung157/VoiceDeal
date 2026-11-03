// 상점 캐릭터(AVATAR_*)마다 쓸 그림. 멀티플레이 자리와 상점 미리보기가 같은 그림을 쓴다. 모르는 ID는 기본 캐릭터로 보인다.
import beggarImage from '../assets/avatar-beggar.webp';
import hoodieImage from '../assets/avatar-hoodie.webp';
import kingImage from '../assets/avatar-king.webp';
import monkeyBeggarImage from '../assets/avatar-monkey-beggar.webp';
import monkeyHoodieImage from '../assets/avatar-monkey-hoodie.webp';
import monkeyKingImage from '../assets/avatar-monkey-king.webp';
import monkeyDealerImage from '../assets/avatar-monkey-dealer.webp';

const ART: Record<string, { src: string; alt: string }> = {
  AVATAR_BEGGAR: { src: beggarImage, alt: '누더기 너구리' },
  AVATAR_HOODIE: { src: hoodieImage, alt: '후드 너구리' },
  AVATAR_KING: { src: kingImage, alt: '왕 너구리' },
  AVATAR_MONKEY_BEGGAR: { src: monkeyBeggarImage, alt: '누더기 원숭이' },
  AVATAR_MONKEY_HOODIE: { src: monkeyHoodieImage, alt: '모자 원숭이' },
  AVATAR_MONKEY_KING: { src: monkeyKingImage, alt: '왕 원숭이' },
  AVATAR_MONKEY_DEALER: { src: monkeyDealerImage, alt: '딜러 원숭이' },
};

export const avatarArt = (avatar?: string | null) => (avatar && ART[avatar]) || ART.AVATAR_BEGGAR;

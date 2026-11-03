import { expect, it } from 'vitest';
import { dealerArt, dealerImageClass } from './dealerArt';

it('펭귄은 자기 그림을, 나머지(색만 바꾼 너구리·모르는 값)는 너구리 그림을 쓴다', () => {
  expect(dealerArt('DEALER_PENGUIN')).toMatchObject({ alt: '펭귄 딜러' });
  // 그림은 빌드에서 data URI로 들어갈 수 있어 파일 이름 대신 너구리 그림과 다른지만 본다.
  expect(dealerArt('DEALER_PENGUIN').src).not.toBe(dealerArt().src);
  for (const dealer of ['DEALER_CLASSIC', 'DEALER_MINT', 'NOPE', undefined]) expect(dealerArt(dealer)).toMatchObject({ alt: '너구리 딜러' });
});

it('사진인 펭귄만 액자 모양 클래스를 더한다', () => {
  expect(dealerImageClass('DEALER_PENGUIN')).toBe('dealer-image framed');
  expect(dealerImageClass('DEALER_MINT')).toBe('dealer-image');
  expect(dealerImageClass()).toBe('dealer-image');
});

import { expect, it } from 'vitest';
import { dealerArt } from './dealerArt';

it('펭귄·원숭이는 자기 그림을, 나머지(색만 바꾼 너구리·모르는 값)는 너구리 그림을 쓴다', () => {
  expect(dealerArt('DEALER_PENGUIN')).toMatchObject({ alt: '펭귄 딜러' });
  // 그림은 빌드에서 data URI로 들어갈 수 있어 파일 이름 대신 너구리 그림과 다른지만 본다.
  expect(dealerArt('DEALER_PENGUIN').src).not.toBe(dealerArt().src);
  expect(dealerArt('DEALER_MONKEY')).toMatchObject({ alt: '원숭이 딜러' });
  expect(new Set([dealerArt().src, dealerArt('DEALER_PENGUIN').src, dealerArt('DEALER_MONKEY').src]).size).toBe(3);
  for (const dealer of ['DEALER_CLASSIC', 'DEALER_MINT', 'NOPE', undefined]) expect(dealerArt(dealer)).toMatchObject({ alt: '너구리 딜러' });
});

import { expect, it } from 'vitest';
import { avatarArt } from './avatarArt';

it('캐릭터마다 다른 그림을 쓰고, 없거나 모르는 ID는 기본(누더기 너구리)으로 보인다', () => {
  const sources = ['AVATAR_BEGGAR', 'AVATAR_HOODIE', 'AVATAR_KING', 'AVATAR_MONKEY_BEGGAR', 'AVATAR_MONKEY_HOODIE', 'AVATAR_MONKEY_KING', 'AVATAR_MONKEY_DEALER']
    .map((id) => avatarArt(id).src);
  expect(new Set(sources).size).toBe(7);
  expect(avatarArt('AVATAR_KING').alt).toBe('왕 너구리');
  expect(avatarArt('AVATAR_MONKEY_KING').alt).toBe('왕 원숭이');
  expect(avatarArt(undefined)).toEqual(avatarArt('AVATAR_BEGGAR'));
  expect(avatarArt('AVATAR_NOPE').alt).toBe('누더기 너구리');
});

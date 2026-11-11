// @vitest-environment jsdom
import { render, screen } from '@testing-library/react';
import { expect, it } from 'vitest';
import { NameTag } from './NameTag';

const tag = (name: string) => screen.getByText(name).closest('.name-tag') as HTMLElement;

it('착용한 테두리만 바깥 칸의 data 속성으로 씌우고, 없음·옛 응답은 글자만 보인다', () => {
  render(<><NameTag name="금빛씨" frame="FRAME_GOLD" /><NameTag name="기본씨" frame="FRAME_NONE" /><NameTag name="옛응답" /></>);
  expect(tag('금빛씨').dataset.nameFrame).toBe('FRAME_GOLD');
  expect(tag('기본씨').dataset.nameFrame).toBeUndefined();
  expect(tag('옛응답').dataset.nameFrame).toBeUndefined();
});

it('닉네임 색깔은 안쪽 글자에 따로 입히고, 기본·옛 응답은 색을 두지 않는다', () => {
  render(<><NameTag name="둘다" frame="FRAME_RAINBOW" color="COLOR_RAINBOW" /><NameTag name="기본색" color="COLOR_NONE" /><NameTag name="옛색" /></>);
  expect(screen.getByText('둘다').dataset.nameColor).toBe('COLOR_RAINBOW');
  expect(tag('둘다').dataset.nameFrame).toBe('FRAME_RAINBOW');
  expect(screen.getByText('기본색').dataset.nameColor).toBeUndefined();
  expect(screen.getByText('옛색').dataset.nameColor).toBeUndefined();
});

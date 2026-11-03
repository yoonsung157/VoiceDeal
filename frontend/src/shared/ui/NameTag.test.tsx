// @vitest-environment jsdom
import { render, screen } from '@testing-library/react';
import { expect, it } from 'vitest';
import { NameTag } from './NameTag';

it('착용한 테두리만 data 속성으로 씌우고, 없음·옛 응답은 글자만 보인다', () => {
  render(<><NameTag name="금빛씨" frame="FRAME_GOLD" /><NameTag name="기본씨" frame="FRAME_NONE" /><NameTag name="옛응답" /></>);
  expect(screen.getByText('금빛씨').dataset.nameFrame).toBe('FRAME_GOLD');
  expect(screen.getByText('기본씨').dataset.nameFrame).toBeUndefined();
  expect(screen.getByText('옛응답').dataset.nameFrame).toBeUndefined();
});

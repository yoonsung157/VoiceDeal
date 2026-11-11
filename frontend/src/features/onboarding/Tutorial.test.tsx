// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import type { Storage } from '../../shared/storage';

const played: string[] = [];
vi.mock('../../shared/sound/engine', () => ({ playSound: (name: string) => { played.push(name); return true; } }));

import { SLIDES, Tutorial, TutorialReplay, clearTutorialPending, isTutorialPending, markTutorialPending } from './Tutorial';

afterEach(() => { cleanup(); played.length = 0; });

function memory(): Storage {
  const data: Record<string, string> = {};
  return { get: (k) => data[k] ?? null, set: (k, v) => { data[k] = v; }, remove: (k) => { delete data[k]; } };
}

it('가입한 회원만 표시가 남고, 지우면 다시 뜨지 않는다', () => {
  const storage = memory();
  expect(isTutorialPending(7, storage)).toBe(false);
  markTutorialPending(7, storage);
  expect(isTutorialPending(7, storage)).toBe(true);
  // 같은 브라우저에서 다른 회원으로 로그인하면 띄우지 않는다.
  expect(isTutorialPending(8, storage)).toBe(false);
  clearTutorialPending(storage);
  expect(isTutorialPending(7, storage)).toBe(false);
});

it('다음·이전으로 넘기고, 마지막 장에서 바카라로 가거나 닫는다', () => {
  const onClose = vi.fn();
  render(<Tutorial open onClose={onClose} />);
  expect(screen.getByRole('heading', { name: SLIDES[0].title })).toBeTruthy();
  expect(screen.queryByRole('button', { name: '이전' })).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: '다음' }));
  expect(screen.getByRole('heading', { name: SLIDES[1].title })).toBeTruthy();
  expect(played).toEqual(['page']);
  fireEvent.click(screen.getByRole('button', { name: '이전' }));
  expect(screen.getByRole('heading', { name: SLIDES[0].title })).toBeTruthy();
  for (let i = 1; i < SLIDES.length; i += 1) fireEvent.click(screen.getByRole('button', { name: '다음' }));
  expect(screen.getByText(`WELCOME · ${SLIDES.length}/${SLIDES.length}`)).toBeTruthy();
  expect(screen.queryByRole('button', { name: '다음' })).toBeNull();
  const start = screen.getByRole('link', { name: '바카라부터 해 보기' });
  expect(start.getAttribute('href')).toBe('#/baccarat');
  fireEvent.click(start);
  fireEvent.click(screen.getByRole('button', { name: '로비 둘러보기' }));
  expect(onClose).toHaveBeenCalledTimes(2);
});

it('첫 장의 건너뛰기와 ×로 닫는다', () => {
  const onClose = vi.fn();
  render(<Tutorial open onClose={onClose} />);
  fireEvent.click(screen.getByRole('button', { name: '건너뛰기' }));
  fireEvent.click(screen.getByRole('button', { name: '안내 닫기' }));
  expect(onClose).toHaveBeenCalledTimes(2);
});

it('닫혀 있으면 보이지 않고, 마이페이지 버튼으로 첫 장부터 다시 연다', () => {
  render(<TutorialReplay />);
  expect(screen.queryByRole('heading', { name: SLIDES[0].title })).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: '튜토리얼 다시 보기' }));
  expect(screen.getByRole('heading', { name: SLIDES[0].title })).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: '다음' }));
  fireEvent.click(screen.getByRole('button', { name: '안내 닫기' }));
  expect(screen.queryByRole('heading', { name: SLIDES[1].title })).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: '튜토리얼 다시 보기' }));
  expect(screen.getByRole('heading', { name: SLIDES[0].title })).toBeTruthy();
});

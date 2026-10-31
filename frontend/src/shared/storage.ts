export interface Storage { get(key: string): string | null; set(key: string, value: string): void; remove(key: string): void }

// 사생활 보호 모드 등에서 localStorage 접근이 실패해도 게임은 계속되게 한다.
export const browserStorage: Storage = {
  get: (key) => { try { return localStorage.getItem(key); } catch { return null; } },
  set: (key, value) => { try { localStorage.setItem(key, value); } catch { /* 저장 없이 진행 */ } },
  remove: (key) => { try { localStorage.removeItem(key); } catch { /* 무시 */ } },
};

export const DEV_USER_KEY = 'voicedeal.devUserId';
export function readDevUserId(): number | null {
  const id = Number(browserStorage.get(DEV_USER_KEY));
  return Number.isInteger(id) && id > 0 ? id : null;
}

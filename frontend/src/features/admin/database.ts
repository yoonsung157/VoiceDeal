// 대시보드의 DB 크기·큰 표·정리 작업 결과(AdminDatabaseStatus). 정리는 한 시간마다 도니 두 시간 넘게 소식이 없으면 경고한다.
import { isNumber, isObject } from '../../shared/api/client';
import { bytes } from './server';
import type { ServerRow } from './server';

export interface DatabaseTable { name: string; totalBytes: number; rows: number }
export interface CleanupRun { label: string; at: string; count: number }
export interface DatabaseStatus { totalBytes: number; tables: DatabaseTable[]; cleanup: CleanupRun[] }

const isTable = (v: unknown): v is DatabaseTable => isObject(v) && typeof v.name === 'string' && isNumber(v.totalBytes) && isNumber(v.rows);
const isRun = (v: unknown): v is CleanupRun => isObject(v) && typeof v.label === 'string' && typeof v.at === 'string' && isNumber(v.count);
export const isDatabaseStatus = (v: unknown): v is DatabaseStatus => isObject(v) && isNumber(v.totalBytes)
  && Array.isArray(v.tables) && v.tables.every(isTable) && Array.isArray(v.cleanup) && v.cleanup.every(isRun);

const STALE_MS = 2 * 3600_000;
const count = (value: number) => value.toLocaleString('ko-KR');

/** time은 화면의 한국 시간 표시 함수, now는 정리 소식이 오래됐는지 볼 기준 시각이다. */
export function databaseNotice(status: DatabaseStatus | undefined, time: (value: string) => string, now = Date.now()):
  { tone: 'ok' | 'warn' | 'muted'; title: string; tables: ServerRow[]; cleanup: ServerRow[] } {
  if (!status) return { tone: 'muted', title: 'DB 정보 없음', tables: [], cleanup: [] };
  const tables = status.tables.map((table) => ({ label: table.name, value: `${bytes(table.totalBytes)} · 약 ${count(table.rows)}줄`, warn: false }));
  const cleanup = status.cleanup.map((run) => {
    const at = Date.parse(run.at);
    return { label: run.label, value: `${count(run.count)}개 · ${time(run.at)}`, warn: !Number.isFinite(at) || now - at > STALE_MS };
  });
  const title = `DB 크기 ${bytes(status.totalBytes)}`;
  return cleanup.some((row) => row.warn) ? { tone: 'warn', title: `${title} · 정리 작업이 두 시간 넘게 안 돎`, tables, cleanup } : { tone: 'ok', title, tables, cleanup };
}

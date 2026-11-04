// 대시보드의 운영 서버 상태. 기준 판정(warn)은 서버(AdminServerStatus)가 하고, 여기서는 보여 줄 문구만 정한다.
import { isNumber, isObject } from '../../shared/api/client';

export interface Gauge { totalBytes: number; freeBytes: number; warn: boolean }
export interface Heap { maxBytes: number; usedBytes: number; usedAfterGcBytes: number; warn: boolean }
export interface ServerStatus { disk: Gauge | null; memory: Gauge | null; heap: Heap; errors: { last24h: number; countingSince: string; warn: boolean } }

const isGauge = (v: unknown): v is Gauge => isObject(v) && isNumber(v.totalBytes) && isNumber(v.freeBytes) && typeof v.warn === 'boolean';
export const isServerStatus = (v: unknown): v is ServerStatus => isObject(v)
  && (v.disk === null || isGauge(v.disk)) && (v.memory === null || isGauge(v.memory))
  && isObject(v.heap) && isNumber(v.heap.maxBytes) && isNumber(v.heap.usedBytes) && isNumber(v.heap.usedAfterGcBytes) && typeof v.heap.warn === 'boolean'
  && isObject(v.errors) && isNumber(v.errors.last24h) && typeof v.errors.countingSince === 'string' && typeof v.errors.warn === 'boolean';

export const bytes = (value: number) => value >= 1024 ** 3 ? `${(value / 1024 ** 3).toFixed(1)}GB`
  : value >= 1024 ** 2 ? `${Math.round(value / 1024 ** 2)}MB` : `${Math.round(value / 1024)}KB`;
const percent = (part: number, total: number) => total > 0 ? Math.round(part * 100 / total) : 0;

export interface ServerRow { label: string; value: string; warn: boolean }

/** now는 오류 수를 센 기간이 24시간보다 짧은지(앱 재시작 뒤) 알리는 데 쓴다. */
export function serverNotice(status: ServerStatus | undefined, now = Date.now()): { tone: 'ok' | 'warn' | 'muted'; title: string; rows: ServerRow[] } {
  if (!status) return { tone: 'muted', title: '서버 상태 정보 없음', rows: [] };
  const rows: ServerRow[] = [];
  const { disk, memory, heap, errors } = status;
  rows.push(disk ? { label: '디스크 여유', value: `${bytes(disk.freeBytes)} / ${bytes(disk.totalBytes)} (${percent(disk.freeBytes, disk.totalBytes)}%)`, warn: disk.warn }
    : { label: '디스크 여유', value: '읽지 못함', warn: false });
  rows.push(memory ? { label: '메모리 여유', value: `${bytes(memory.freeBytes)} / ${bytes(memory.totalBytes)} (${percent(memory.freeBytes, memory.totalBytes)}%)`, warn: memory.warn }
    : { label: '메모리 여유', value: '읽지 못함', warn: false });
  rows.push({ label: '앱 힙(GC 직후)', value: `${bytes(heap.usedAfterGcBytes)} / ${bytes(heap.maxBytes)} (${percent(heap.usedAfterGcBytes, heap.maxBytes)}%) · 지금 ${bytes(heap.usedBytes)}`, warn: heap.warn });
  const since = Date.parse(errors.countingSince);
  const short = Number.isFinite(since) && now - since < 24 * 3600_000;
  rows.push({ label: short ? '오류 로그(앱 시작 후)' : '오류 로그(최근 24시간)', value: `${errors.last24h.toLocaleString('ko-KR')}건`, warn: errors.warn });
  const warned = rows.filter((row) => row.warn).map((row) => row.label.replace(/\(.*\)/, ''));
  return warned.length ? { tone: 'warn', title: `서버 확인 필요: ${warned.join('·')}`, rows } : { tone: 'ok', title: '서버 상태 정상', rows };
}

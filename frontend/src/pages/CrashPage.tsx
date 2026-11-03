import { ROUTE_HREF } from '../app/routes';
import { CrashTable } from '../features/crash/CrashTable';

export function CrashPage() {
  return <>
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    <CrashTable />
  </>;
}

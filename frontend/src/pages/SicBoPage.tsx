import { ROUTE_HREF } from '../app/routes';
import { SicBoTable } from '../features/sicBo/SicBoTable';

export function SicBoPage() {
  return <>
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    <SicBoTable />
  </>;
}

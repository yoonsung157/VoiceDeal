import { ROUTE_HREF } from '../app/routes';
import { SlotTable } from '../features/slot/SlotTable';

export function SlotPage() {
  return <>
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    <SlotTable />
  </>;
}

import { ROUTE_HREF } from '../app/routes';
import { VideoPokerTable } from '../features/videoPoker/VideoPokerTable';

export function VideoPokerPage() {
  return <>
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    <VideoPokerTable />
  </>;
}

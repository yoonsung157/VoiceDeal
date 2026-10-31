import { ROUTE_HREF } from '../app/routes';
import { VoicePanel } from '../features/voice/VoicePanel';

export function VoiceLabPage() {
  return <>
    <a className="back-link" href={ROUTE_HREF.home}>← 로비</a>
    <VoicePanel />
  </>;
}

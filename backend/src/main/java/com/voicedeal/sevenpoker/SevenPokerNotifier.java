package com.voicedeal.sevenpoker;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.util.UriComponentsBuilder;

import com.voicedeal.common.ChangeSocket;

/**
 * 세븐 포커 WebSocket 알림. 연결 주소 {@code /api/seven-poker/ws?roomId=N}은 그 방을, roomId 없이는 로비를 구독한다.
 * 알림에는 카드나 칩을 넣지 않고 "바뀜"만 알린다. 받은 쪽은 HTTP로 최신 상태를 다시 조회한다.
 * 쓰기 트랜잭션 안에서 부르면 커밋된 뒤에만 보내고(롤백되면 보내지 않음), 한 트랜잭션의 같은 방 알림은 한 번만 보낸다.
 * 로비(방 번호 없이 연결한 사람)에는 로비에 보이는 값(방 생김·닫힘, 인원, 판 시작·끝, 방장·이름)이 바뀔 때만 보낸다
 * ({@link #roomChanged}). 베팅·초이스처럼 방 안만 바뀌면 그 방에만 보낸다({@link #handChanged}, 백엔드 점검 2-3).
 * 세 포커 게임(세븐 포커·홀덤·하이로우)이 이 연결 주소를 함께 쓰므로 로비는 게임을 가리지 않고 받는다.
 * 연결 관리·보내기는 {@link ChangeSocket}이 한다. 여러 대로 늘리면 서버 사이 전달이 필요하다(PROJECT.md 미정 사항).
 */
@Component
public class SevenPokerNotifier extends ChangeSocket<Map<Long, Boolean>> {

	private static final String ROOM_ATTRIBUTE = "sevenPokerRoomId";

	/** 로비에 보이는 값(방 생김·닫힘, 인원, 판 시작·끝, 방장·이름)이 바뀌었음을 그 방과 로비에 알린다. */
	public void roomChanged(long roomId) {
		changed(roomId, true);
	}

	/** 방 안만 바뀌었음(베팅·초이스·선언·자리 비움 등)을 그 방에만 알린다. */
	public void handChanged(long roomId) {
		changed(roomId, false);
	}

	/** 모아 두는 값은 방 번호 → 로비에도 보낼지다. */
	private void changed(long roomId, boolean lobby) {
		Map<Long, Boolean> pending = pending(LinkedHashMap::new);
		if (pending == null) {
			committed(Map.of(roomId, lobby));
		}
		else {
			pending.merge(roomId, lobby, Boolean::logicalOr);
		}
	}

	@Override
	protected void committed(Map<Long, Boolean> rooms) {
		boolean lobby = rooms.containsValue(true);
		for (WebSocketSession session : connections()) {
			Long subscribed = (Long) session.getAttributes().get(ROOM_ATTRIBUTE);
			if (subscribed == null) {
				if (lobby) {
					deliver(session, "{\"type\":\"rooms-changed\"}");
				}
			}
			else if (rooms.containsKey(subscribed)) {
				deliver(session, "{\"type\":\"room-changed\",\"roomId\":" + subscribed + "}");
			}
		}
	}

	@Override
	protected boolean subscribe(WebSocketSession session) {
		String roomParam = session.getUri() == null ? null
				: UriComponentsBuilder.fromUri(session.getUri()).build().getQueryParams().getFirst("roomId");
		if (roomParam != null) {
			try {
				session.getAttributes().put(ROOM_ATTRIBUTE, Long.parseLong(roomParam));
			} catch (NumberFormatException e) {
				return false;
			}
		}
		return true;
	}

	int connectionCount() {
		return connections().size();
	}
}

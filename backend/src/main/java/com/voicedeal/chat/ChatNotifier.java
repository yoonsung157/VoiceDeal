package com.voicedeal.chat;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.util.UriComponentsBuilder;

import com.voicedeal.common.ChangeSocket;

/**
 * 채팅 WebSocket 알림. 연결 주소 {@code /api/chat/ws?channel=baccarat}로 그 채팅방을 구독한다.
 * 알림은 "바뀜"만 알리고 받은 쪽은 HTTP로 최근 메시지를 다시 읽는다. 연결 관리·보내기는 {@link ChangeSocket}이 한다.
 */
@Component
public class ChatNotifier extends ChangeSocket<Set<String>> {

	private static final String CHANNEL_ATTRIBUTE = "chatChannel";

	/** 채팅방에 새 메시지가 있거나 지워졌음을 알린다. 쓰기 트랜잭션 안이면 커밋된 뒤에만 보낸다. */
	public void changed(String channel) {
		Set<String> pending = pending(LinkedHashSet::new);
		if (pending == null) {
			committed(Set.of(channel));
		}
		else {
			pending.add(channel);
		}
	}

	@Override
	protected void committed(Set<String> channels) {
		for (WebSocketSession session : connections()) {
			Object channel = session.getAttributes().get(CHANNEL_ATTRIBUTE);
			if (channels.contains(channel)) {
				deliver(session, "{\"type\":\"chat-changed\",\"channel\":\"" + channel + "\"}");
			}
		}
	}

	@Override
	protected boolean subscribe(WebSocketSession session) {
		String raw = session.getUri() == null ? null
				: UriComponentsBuilder.fromUri(session.getUri()).build(true).getQueryParams().getFirst("channel");
		String channel = raw == null ? null : ChatService.channel(URLDecoder.decode(raw, StandardCharsets.UTF_8));
		if (channel == null) {
			return false;
		}
		session.getAttributes().put(CHANNEL_ATTRIBUTE, channel);
		return true;
	}
}

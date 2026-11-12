package com.voicedeal.poker;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 세 포커 게임이 같이 쓰는 예약 처리(백엔드 점검 3-7). 1초마다 마감이 지난 판(시간 초과)과 예약 시각이 지난 방(다음 판 자동 시작)을,
 * 1분마다 오래 활동이 없는 방(첫 판을 시작하지 않은 방·혼자 남은 방)을 처리한다. 마감 시각이 DB에 있어 서버를 다시 켜도 이어서 처리된다.
 * 게임마다 하위 클래스가 빈이 되고, 켜고 끄는 설정(voicedeal.{게임}.scheduler)도 하위 클래스에 있다. 통합 테스트는 끄고 서비스를 직접 부른다.
 */
public abstract class PokerScheduler {

	private static final Logger log = LoggerFactory.getLogger(PokerScheduler.class);

	private final PokerTableRepository poker;
	private final PokerRoomService<?, ?, ?> service;
	private final String name;
	private final int idleRoomMinutes;

	/** name은 로그에 남길 게임 이름이다. */
	protected PokerScheduler(PokerTableRepository poker, PokerRoomService<?, ?, ?> service, String name,
			int idleRoomMinutes) {
		this.poker = poker;
		this.service = service;
		this.name = name;
		this.idleRoomMinutes = idleRoomMinutes;
	}

	@Scheduled(fixedDelay = 1000)
	public void tick() {
		for (long roundId : poker.dueRounds()) {
			try {
				service.timeoutRound(roundId);
			} catch (RuntimeException e) {
				log.error("{} timeout failed for round {}", name, roundId, e);
			}
		}
		for (long roomId : poker.dueRooms()) {
			try {
				service.startDueHand(roomId);
			} catch (RuntimeException e) {
				log.error("{} next hand failed for room {}", name, roomId, e);
			}
		}
	}

	@Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
	public void closeIdleRooms() {
		for (long roomId : poker.idleRooms(idleRoomMinutes)) {
			try {
				service.closeIdleRoom(roomId);
			} catch (RuntimeException e) {
				log.error("{} idle close failed for room {}", name, roomId, e);
			}
		}
	}
}

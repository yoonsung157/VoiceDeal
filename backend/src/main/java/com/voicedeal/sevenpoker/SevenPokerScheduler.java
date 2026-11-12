package com.voicedeal.sevenpoker;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 1초마다 마감이 지난 판(시간 초과)과 예약 시각이 지난 방(다음 판 자동 시작)을 처리한다.
 * 마감 시각이 DB에 있어 서버를 다시 켜도 이어서 처리된다. 통합 테스트는 끄고 서비스를 직접 부른다.
 */
@Component
@EnableScheduling
@Profile("!skeleton")
@ConditionalOnProperty(name = "voicedeal.seven-poker.scheduler", havingValue = "true", matchIfMissing = true)
public class SevenPokerScheduler {

	private static final Logger log = LoggerFactory.getLogger(SevenPokerScheduler.class);

	private final SevenPokerRepository poker;
	private final SevenPokerService service;
	private final SevenPokerNotifier notifier;

	public SevenPokerScheduler(SevenPokerRepository poker, SevenPokerService service, SevenPokerNotifier notifier) {
		this.poker = poker;
		this.service = service;
		this.notifier = notifier;
	}

	/** 30초마다 포커 알림 연결(세븐 포커·홀덤·하이로우 함께)에 ping을 보내 끊긴 연결을 뺀다. */
	@Scheduled(fixedDelay = 30_000)
	public void ping() {
		notifier.ping();
	}

	@Scheduled(fixedDelay = 1000)
	public void tick() {
		for (long roundId : poker.dueRounds()) {
			try {
				service.timeoutRound(roundId);
			} catch (RuntimeException e) {
				log.error("seven poker timeout failed for round {}", roundId, e);
			}
		}
		for (long roomId : poker.dueRooms()) {
			try {
				service.startDueHand(roomId);
			} catch (RuntimeException e) {
				log.error("seven poker next hand failed for room {}", roomId, e);
			}
		}
	}

	/** 1분마다 오래 활동이 없는 방을 닫는다(첫 판을 시작하지 않은 방·혼자 남은 방). */
	@Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
	public void closeIdleRooms() {
		for (long roomId : poker.idleRooms(SevenPokerRules.IDLE_ROOM_MINUTES)) {
			try {
				service.closeIdleRoom(roomId);
			} catch (RuntimeException e) {
				log.error("seven poker idle close failed for room {}", roomId, e);
			}
		}
	}
}

package com.voicedeal.holdem;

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
@ConditionalOnProperty(name = "voicedeal.holdem.scheduler", havingValue = "true", matchIfMissing = true)
public class HoldemScheduler {

	private static final Logger log = LoggerFactory.getLogger(HoldemScheduler.class);

	private final HoldemRepository poker;
	private final HoldemService service;

	public HoldemScheduler(HoldemRepository poker, HoldemService service) {
		this.poker = poker;
		this.service = service;
	}

	@Scheduled(fixedDelay = 1000)
	public void tick() {
		for (long roundId : poker.dueRounds()) {
			try {
				service.timeoutRound(roundId);
			} catch (RuntimeException e) {
				log.error("holdem timeout failed for round {}", roundId, e);
			}
		}
		for (long roomId : poker.dueRooms()) {
			try {
				service.startDueHand(roomId);
			} catch (RuntimeException e) {
				log.error("holdem next hand failed for room {}", roomId, e);
			}
		}
	}
}

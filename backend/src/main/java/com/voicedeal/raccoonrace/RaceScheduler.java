package com.voicedeal.raccoonrace;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.voicedeal.livetable.LiveTableNotifier;

/**
 * 너구리 경주 판을 0.25초마다 진행한다(마감 → 출발 → 도착·정산 → 다음 판 또는 쉬기).
 * 단계와 시각이 DB에 있어 서버를 다시 켜도 이어진다. 통합 테스트는 끄고 서비스를 직접 부른다.
 */
@Component
@EnableScheduling
@Profile("!skeleton")
@ConditionalOnProperty(name = "voicedeal.live-tables.scheduler", havingValue = "true", matchIfMissing = true)
public class RaceScheduler {

	private static final Logger log = LoggerFactory.getLogger(RaceScheduler.class);

	private final RaceService service;
	private final RaceRepository race;
	private final LiveTableNotifier notifier;

	public RaceScheduler(RaceService service, RaceRepository race, LiveTableNotifier notifier) {
		this.service = service;
		this.race = race;
		this.notifier = notifier;
	}

	@Scheduled(fixedDelay = 250)
	public void tick() {
		try {
			RaceRepository.Table table = race.find();
			switch (table.phase()) {
				case "BETTING" -> {
					if (table.due()) {
						service.start();
					}
				}
				case "RUNNING" -> {
					if (table.due()) {
						service.finish();
					}
				}
				default -> {
					int watchers = notifier.watchers(RaceService.GAME);
					if (("SHOWING".equals(table.phase()) && table.due()) || ("IDLE".equals(table.phase()) && watchers > 0)) {
						service.advance(watchers);
					}
				}
			}
		} catch (RuntimeException e) {
			log.error("raccoon race tick failed", e);
		}
	}
}

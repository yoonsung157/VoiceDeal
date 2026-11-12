package com.voicedeal.livetable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 1초마다 공유 테이블의 판을 진행한다(마감 → 정산 → 다음 판 또는 쉬기). 단계와 끝 시각이 DB에 있어 서버를 다시 켜도 이어진다.
 * 쉬는 중이고 보는 사람이 없거나 지금 단계의 끝 시각 전이면 DB를 보지 않는다({@link PhaseClock}).
 * 30초마다 WebSocket ping을 보내 끊긴 연결을 보는 사람 수에서 뺀다. 통합 테스트는 끄고 서비스를 직접 부른다.
 */
@Component
@EnableScheduling
@Profile("!skeleton")
@ConditionalOnProperty(name = "voicedeal.live-tables.scheduler", havingValue = "true", matchIfMissing = true)
public class LiveTableScheduler {

	private static final Logger log = LoggerFactory.getLogger(LiveTableScheduler.class);

	private final LiveTableService service;
	private final LiveTableRepository tables;
	private final LiveTableNotifier notifier;
	private final PhaseClock clock = new PhaseClock();

	public LiveTableScheduler(LiveTableService service, LiveTableRepository tables, LiveTableNotifier notifier) {
		this.service = service;
		this.tables = tables;
		this.notifier = notifier;
	}

	@Scheduled(fixedDelay = 1000)
	public void tick() {
		for (String game : service.games()) {
			int watchers = notifier.watchers(game);
			if (!clock.due(game, watchers)) {
				continue;
			}
			try {
				LiveTableRepository.Table table = tables.find(game).orElseThrow();
				boolean acted = true;
				if ("BETTING".equals(table.phase()) && table.due()) {
					service.close(game);
					service.settle(game);
				}
				else if ("CLOSING".equals(table.phase())) {
					service.settle(game);
				}
				else if (("SHOWING".equals(table.phase()) && table.due()) || ("IDLE".equals(table.phase()) && watchers > 0)) {
					service.advance(game, watchers);
				}
				else {
					acted = false;
				}
				clock.seen(game, table.phase(), table.remaining(), acted);
			} catch (RuntimeException e) {
				clock.forget(game);
				log.error("live table tick failed for {}", game, e);
			}
		}
	}

	@Scheduled(fixedDelay = 30_000)
	public void ping() {
		notifier.ping();
	}
}

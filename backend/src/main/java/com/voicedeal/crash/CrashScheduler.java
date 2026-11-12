package com.voicedeal.crash;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.voicedeal.livetable.LiveTableNotifier;
import com.voicedeal.livetable.PhaseClock;

/**
 * 크래시 판을 0.2초마다 진행한다(마감 → 출발 → 터짐 → 다음 판 또는 쉬기). 터지는 순간을 놓치지 않게 공유 테이블(1초)보다 짧게 돈다.
 * 단계와 시각이 DB에 있어 서버를 다시 켜도 이어진다. 쉬는 중이고 보는 사람이 없거나 지금 단계의 끝 시각 전이면 DB를 보지 않는다({@link PhaseClock}). 통합 테스트는 끄고 서비스를 직접 부른다.
 */
@Component
@EnableScheduling
@Profile("!skeleton")
@ConditionalOnProperty(name = "voicedeal.live-tables.scheduler", havingValue = "true", matchIfMissing = true)
public class CrashScheduler {

	private static final Logger log = LoggerFactory.getLogger(CrashScheduler.class);

	private final CrashService service;
	private final CrashRepository crash;
	private final LiveTableNotifier notifier;
	private final PhaseClock clock = new PhaseClock();

	public CrashScheduler(CrashService service, CrashRepository crash, LiveTableNotifier notifier) {
		this.service = service;
		this.crash = crash;
		this.notifier = notifier;
	}

	@Scheduled(fixedDelay = 200)
	public void tick() {
		int watchers = notifier.watchers(CrashService.GAME);
		if (!clock.due(CrashService.GAME, watchers)) {
			return;
		}
		try {
			CrashRepository.Table table = crash.find();
			boolean acted = true;
			if ("BETTING".equals(table.phase()) && table.due()) {
				service.start();
			}
			else if ("RUNNING".equals(table.phase()) && table.due()) {
				service.crash();
			}
			else if (("SHOWING".equals(table.phase()) && table.due()) || ("IDLE".equals(table.phase()) && watchers > 0)) {
				service.advance(watchers);
			}
			else {
				acted = false;
			}
			clock.seen(CrashService.GAME, table.phase(), table.remaining(), acted);
		} catch (RuntimeException e) {
			clock.forget(CrashService.GAME);
			log.error("crash tick failed", e);
		}
	}
}

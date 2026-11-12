package com.voicedeal.sevenpoker;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.voicedeal.poker.PokerScheduler;

/** 세븐 포커 시간 초과·다음 판 자동 시작·빈 방 정리와 포커 알림 ping. 처리 내용은 {@link PokerScheduler}에 있다. */
@Component
@EnableScheduling
@Profile("!skeleton")
@ConditionalOnProperty(name = "voicedeal.seven-poker.scheduler", havingValue = "true", matchIfMissing = true)
public class SevenPokerScheduler extends PokerScheduler {

	private final SevenPokerNotifier notifier;

	public SevenPokerScheduler(SevenPokerRepository poker, SevenPokerService service, SevenPokerNotifier notifier) {
		super(poker, service, "seven poker", SevenPokerRules.IDLE_ROOM_MINUTES);
		this.notifier = notifier;
	}

	/** 30초마다 포커 알림 연결(세븐 포커·홀덤·하이로우 함께)에 ping을 보내 끊긴 연결을 뺀다. */
	@Scheduled(fixedDelay = 30_000)
	public void ping() {
		notifier.ping();
	}
}

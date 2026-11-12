package com.voicedeal.holdem;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.stereotype.Component;

import com.voicedeal.poker.PokerScheduler;
import com.voicedeal.sevenpoker.SevenPokerRules;

/** 홀덤 시간 초과·다음 판 자동 시작·빈 방 정리. 처리 내용은 {@link PokerScheduler}에 있다. */
@Component
@EnableScheduling
@Profile("!skeleton")
@ConditionalOnProperty(name = "voicedeal.holdem.scheduler", havingValue = "true", matchIfMissing = true)
public class HoldemScheduler extends PokerScheduler {

	public HoldemScheduler(HoldemRepository poker, HoldemService service) {
		super(poker, service, "holdem", SevenPokerRules.IDLE_ROOM_MINUTES);
	}
}

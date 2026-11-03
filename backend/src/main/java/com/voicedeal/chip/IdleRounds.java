package com.voicedeal.chip;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.voicedeal.blackjack.BlackjackService;
import com.voicedeal.ultimateholdem.UltimateHoldemService;
import com.voicedeal.videopoker.VideoPokerService;

/**
 * 충전·메시지 칩 받기·상점 구매처럼 "진행 중인 게임이 없을 때만" 되는 동작 앞에서, 오래 방치된 판(블랙잭·비디오 포커·얼티밋 홀덤)을
 * 한 번에 끝낸다. 방치 판을 가진 게임을 새로 만들면 여기에 더한다. 호출하는 쪽이 회원 잔액 행을 먼저 잠근다.
 */
@Component
@Profile("!skeleton")
public class IdleRounds {

	private final BlackjackService blackjack;
	private final VideoPokerService videoPoker;
	private final UltimateHoldemService ultimateHoldem;

	public IdleRounds(BlackjackService blackjack, VideoPokerService videoPoker, UltimateHoldemService ultimateHoldem) {
		this.blackjack = blackjack;
		this.videoPoker = videoPoker;
		this.ultimateHoldem = ultimateHoldem;
	}

	/** 방치된 판을 모두 정산하고 바뀐 잔액을 돌려준다. */
	public long closeAll(long userId, long balance) {
		balance = blackjack.closeIdleRound(userId, balance);
		balance = videoPoker.closeIdleRound(userId, balance);
		return ultimateHoldem.closeIdleRound(userId, balance);
	}
}

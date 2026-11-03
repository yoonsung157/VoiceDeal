package com.voicedeal.livetable;

import java.util.List;
import java.util.Optional;

import com.voicedeal.card.CardSource;

/**
 * 공유 테이블 한 게임의 규칙. 판 진행·잠금·칩 기록은 {@link LiveTableService}가 맡고, 여기서는 자리·배분·결과·지급만 정한다.
 *
 * @param <R> 한 판의 결과(카드·점수·승자). 응답에 그대로 내보낸다.
 */
public interface LiveTableRules<R> {

	/** 걸 자리(bets.target에 저장하는 이름)와 금액. */
	record Stake(String target, long stake) {
	}

	/** outcome은 bets.outcome(WIN·LOSE·PUSH), amount는 원금 포함 지급액(지면 0)이다. */
	record Payout(String outcome, long amount) {
	}

	/** game_sessions.game_type과 같은 이름. */
	String gameType();

	int decks();

	/** 화면에서 받은 자리 이름(PLAYER, DRAGON 등)과 금액을 검사해 저장할 자리 이름으로 바꾼다. 잘못되면 ApiException. */
	List<Stake> validate(List<LiveTableService.BetRequest> bets);

	/** 저장한 자리 이름을 화면 자리 이름으로 되돌린다(DT_DRAGON → DRAGON). */
	String spotOf(String target);

	R deal(CardSource cards);

	void store(long roundId, R result);

	Optional<R> load(long roundId);

	Payout payout(String target, long stake, R result);

	/** 결과 기록판에 올리는 승자 이름. */
	String winner(R result);

	/** 결과를 보여 주는 시간(카드 공개 + 가운데 결과). 끝나면 다음 판으로 넘어간다. */
	long showMillis(R result);

	String rulesSnapshot();

	/** 이 슈에서 정산된 판들의 승자(오래된 순). */
	List<String> road(long sessionId, int shoeNo);
}

package com.voicedeal.livetable;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 서버가 단계를 진행하는 공유 판(바카라·드래곤 타이거·크래시·경주)의 테이블 상태. 단계와 끝 시각의 기준은 DB다.
 * open은 BETTING이면서 마감 전인지, due는 지금 단계가 끝났는지, remaining은 끝날 때까지 남은 초(끝 시각이 없으면 null)다.
 */
public interface PhasedTable {

	long sessionId();

	String phase();

	Long roundId();

	OffsetDateTime phaseEndsAt();

	boolean open();

	boolean due();

	OffsetDateTime serverNow();

	Double remaining();

	/** 조회 한 번에 읽는 테이블 상태와 그 사람 잔액(없는 사용자면 null). */
	record ViewState<T extends PhasedTable>(T table, Long balance) {
	}

	/** 다음 판을 열지(OPEN), 결과를 다 보여 줬는데 보는 사람이 없어 쉴지(REST), 아직 아닌지(WAIT). */
	enum Next {
		WAIT, REST, OPEN
	}

	/** 쉬는 테이블이나 결과 보여 주기가 끝난 테이블에서 다음 판을 연다. 보는 사람이 없으면 쉰다. */
	default Next next(int watchers) {
		boolean showingDone = "SHOWING".equals(phase()) && due();
		if (!showingDone && !"IDLE".equals(phase())) {
			return Next.WAIT;
		}
		if (watchers <= 0) {
			return showingDone ? Next.REST : Next.WAIT;
		}
		return Next.OPEN;
	}

	/** 스케줄러가 다음 판 열기(advance)를 부를 때인지. */
	default boolean readyToAdvance(int watchers) {
		return ("SHOWING".equals(phase()) && due()) || ("IDLE".equals(phase()) && watchers > 0);
	}

	/** 조회 공통 부분({@link SharedViews})의 열쇠: 같은 판·같은 단계면 같은 값이다. */
	default List<Object> viewKey() {
		return List.of(sessionId(), String.valueOf(roundId()), phase());
	}
}
